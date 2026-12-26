package info.free.scp.data.ai

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress

/** 从资料到核对完的结果走一遍；模型的回答由本地服务器给出。 */
class ArticleAnalystTest {
    @get:Rule val folder = TemporaryFolder()

    private val requests = ArrayList<String>()
    private val replies = ArrayDeque<Pair<Int, String>>()
    private val server = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
        createContext("/") { exchange ->
            requests += exchange.requestBody.readBytes().decodeToString()
            val (status, text) = replies.removeFirst()
            // 206 表示写到长度上限被截断
            val reason = if (status == 206) ",\"finish_reason\":\"length\"" else ""
            val bytes = """data: {"choices":[{"delta":{"content":${kotlinx.serialization.json.JsonPrimitive(text)}}$reason}]}""".toByteArray()
            exchange.sendResponseHeaders(if (status == 206) 200 else status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val access = AiAccess("key", "http://localhost:${server.address.port}", "test-model")
    private val config = AiConfig(AiProvider.OPENAI, AiProvider.entries.associateWith { access }, check = CheckModel(AiProvider.OPENAI, "check-model"))
    private val pages = mapOf(
        "/a/offset/1" to "<p>甲文第二页，钥匙在乙的手里。</p>", "/b" to "<p>乙文提到了红色的门。</p>", "/c" to "<p>丙文写了海的来历。</p>",
        "/e" to "<p>戊文写了海里的鱼。</p>", "/f" to "<p>己文写了灯塔。</p>"
    )
    private val mentioned = mapOf(
        "/a" to listOf(RelatedDoc("/gone", "没了", 2), RelatedDoc("/b", "乙", 1), RelatedDoc("/d", "丁", 1)),
        "/b" to listOf(RelatedDoc("/a", "甲", 3), RelatedDoc("/d", "丁", 1), RelatedDoc("/c", "丙", 2, contexts = listOf("海来自丙"))),
        "/c" to listOf(RelatedDoc("/e", "戊", 2), RelatedDoc("/f", "己", 1)),
        "/f" to listOf(RelatedDoc("/g", "庚", 1), RelatedDoc("/b", "乙", 1))
    )
    private val analyst = ArticleAnalyst(AiClient(OkHttpClient()) { }, { link, _ -> mentioned[link].orEmpty() }, { base -> if (base == "/a") listOf("/a/offset/1") else emptyList() }) { pages[it] }
    private val article = AnalysisArticle("/a", "甲", "<p>甲文里有一扇红色的门，门后是海。</p>")

    @After fun stop() = server.stop(0)

    private fun run(config: AiConfig = this.config, history: List<Analysis> = emptyList(), onStage: (AnalysisStage) -> Unit = {}): Analysis = runBlocking {
        analyst.analyse(config, article, "速览", "概括", history) { onStage(it.stage) }
    }

    private val answer = "## 概况\n- 门是红色的。[[A1|一扇红色的门]][[C1|红色的门]]\n- 门后是沙漠。[[A1|门后是海]]\n- 有一条龙。[[A1|一条绿色的龙]]"

    @Test fun keepsOnlySupportedClaims() {
        replies += 200 to PICKS
        replies += 200 to answer
        replies += 200 to "1|支持\n2|不支持|原文说门后是海"
        val result = run()
        assertEquals(listOf("门是红色的。"), result.claims.map { it.text })
        assertEquals(listOf("引文不足以支持：原文说门后是海", "引文在原文里找不到"), result.rejected.map { it.problem })
        assertTrue(result.rechecked)
        assertEquals("核对要用另外选的模型", listOf("test-model", "test-model", "check-model"), requests.map(::modelOf))
        assertEquals("check-model", result.checker)
        assertEquals("没能取到：没了", result.note)
        assertTrue("分页不用挑，一定读", "【B】《本文第 2 页》" in requests[1] && "B1 甲文第二页" in requests[1])
        assertEquals(2, result.pages)
        assertFalse("分页不出现在候选里", "本文第 2 页" in requests[0])
        assertTrue("资料要进入请求", "A1 甲文里有一扇红色的门" in requests[1] && "C1 乙文提到了红色的门" in requests[1])
        assertEquals(listOf(Picked("/b", "乙", "门的来历")), result.picked)
        assertFalse("引文对不上的不用再问模型", "有一条龙" in requests[2])
    }

    @Test fun failedRecheckKeepsTheAnswer() {
        replies += 200 to PICKS
        replies += 200 to answer
        replies += 401 to ""
        val result = run()
        assertEquals(2, result.claims.size)
        assertFalse(result.rechecked)
        assertTrue(result.note!!, "第二次核对没有完成" in result.note)
    }

    private val three = "- 门是红色的。[[A1|一扇红色的门]]\n- 门后是海。[[A1|门后是海]]\n- 有红色的门。[[C1|红色的门]]"

    @Test fun missingVerdictsAreNeitherPassedNorFailed() {
        replies += 200 to PICKS
        replies += 200 to three
        replies += 200 to "1|支持\n1|支持\n3|不支持|没有写\n7|支持" // 三行有效编号的数量够了，但缺了第 2 条
        val result = run()
        assertFalse("数量对得上不代表都核对了", result.rechecked)
        assertEquals(listOf("门是红色的。" to false, "门后是海。" to true), result.claims.map { it.text to it.unchecked })
        assertEquals(listOf("有红色的门。"), result.rejected.map { it.text })
        assertTrue(result.note!!, "有 1 条没有得到第二次核对的结果" in result.note)
    }

    @Test fun aTruncatedCheckLeavesTheRestUnchecked() {
        replies += 200 to PICKS
        replies += 200 to three
        replies += 206 to "1|支持\n2|不支"
        val result = run()
        assertFalse(result.rechecked)
        assertEquals(listOf(false, true, true), result.claims.map { it.unchecked })
        assertTrue(result.note!!, "核对的回答没有写完" in result.note)
    }

    @Test fun aCompleteCheckIsMarkedAsSuch() {
        replies += 200 to PICKS
        replies += 200 to three
        replies += 200 to "3|支持\n1|支持\n2|支持\n4|不支持|没有这一条"
        val result = run()
        assertTrue(result.rechecked)
        assertEquals(3, result.claims.size)
        assertTrue(result.claims.none { it.unchecked })
    }

    @Test fun followUpsCarryOnlyCheckedClaims() {
        replies += 200 to PICKS
        replies += 200 to answer
        val first = run(config.copy(recheck = false))
        assertEquals(2, requests.size)
        replies += 200 to "无"
        replies += 200 to "- 原文没有提到。"
        run(config.copy(recheck = false), listOf(first))
        assertTrue("门是红色的" in requests[3])
        assertFalse("一条龙" in requests[3])
    }

    @Test fun deepReachFollowsThePickedArticles() {
        replies += 200 to PICKS
        replies += 200 to "1|海的来历"
        replies += 200 to "1|海里有什么\n2|灯塔的来历"
        replies += 200 to "无"
        replies += 200 to answer
        val stages = ArrayList<AnalysisStage>()
        val result = run(config.copy(recheck = false, reach = Reach.DEEP)) { if (stages.lastOrNull() != it) stages += it }
        assertEquals(listOf("乙", "丙", "戊", "己"), result.picked.map { it.title })
        assertTrue("海来自丙" in requests[1])
        assertFalse("正在读的和第一轮没挑的不再问", "丁" in requests[1] || "1. 甲" in requests[1])
        assertTrue("D1 丙文写了海的来历" in requests[4] && "F1 己文写了灯塔" in requests[4])
        assertTrue("告诉模型读过什么", "已经读过的相关文章：乙、丙" in requests[2])
        assertTrue("挑选和写作都要按深度来", Reach.DEEP.picking in requests[0] && Reach.DEEP.writing in requests[4])
        assertEquals(
            listOf(AnalysisStage.PAGES) + List(3) { listOf(AnalysisStage.PICKING, AnalysisStage.READING) }.flatten() + listOf(AnalysisStage.PICKING, AnalysisStage.THINKING, AnalysisStage.WRITING),
            stages
        )
    }

    private fun modelOf(request: String) = Regex("\"model\":\"([^\"]+)\"").find(request)!!.groupValues[1]

    @Test fun shallowReachAsksOnceAndStaysWithTheArticle() {
        replies += 200 to PICKS
        replies += 200 to answer
        run(config.copy(recheck = false))
        assertEquals("读过乙之后不再往下找", 2, requests.size)
        assertTrue(Reach.SHALLOW.picking in requests[0] && Reach.SHALLOW.writing in requests[1])
    }

    @Test fun numberOfArticlesIsUpToTheModel() {
        val many = (1..40).map { RelatedDoc("/m$it", "第 $it 篇", 1) }
        val analyst = ArticleAnalyst(AiClient(OkHttpClient()) { }, { link, _ -> if (link == "/a") many else emptyList() }, { emptyList() }) { "<p>这一篇是 $it。</p>" }
        replies += 200 to (1..40).joinToString("\n") { "$it|有关" }
        replies += 200 to "- 第四十篇有它自己的名字。[[AO1|这一篇是 /m40]]"
        val result = runBlocking { analyst.analyse(config.copy(recheck = false), article, "速览", "概括", emptyList()) { } }
        assertEquals(40, result.picked.size)
        assertEquals("/m40", result.claims.single().citations.single().link)
    }

    private fun long(name: String, paragraphs: Int) = (1..paragraphs).joinToString("") { "<p>$name 第 $it 段${"，说的是同一件事".repeat(12)}。</p>" }

    /** 本文、乙、丙、丁都很长，乙又提到戊。[loaded] 记下取过哪些。 */
    private fun lengthy(config: AiConfig, vararg answers: String, main: Int = 30, history: List<Analysis> = emptyList()): Pair<Analysis, List<String>> {
        val loaded = java.util.Collections.synchronizedList(ArrayList<String>())
        val mentions = mapOf("/a" to listOf("/b", "/c", "/d", "/f", "/g"), "/b" to listOf("/e"))
        val analyst = ArticleAnalyst(AiClient(OkHttpClient()) { }, { link, _ -> mentions[link].orEmpty().map { RelatedDoc(it, "文章$it", 1) } }, { emptyList() }) { link ->
            loaded += link
            long(link, 40)
        }
        answers.forEach { replies += 200 to it }
        val page = AnalysisArticle("/a", "甲", long("甲", main))
        return runBlocking { analyst.analyse(config, page, "速览", "概括", history) { } } to loaded
    }

    private fun limited(maxInput: Int? = null, limits: AiLimits = AiLimits(), reach: Reach = Reach.DEEP) = config.copy(
        recheck = false, reach = reach, limits = limits, access = config.access.mapValues { it.value.copy(info = maxInput?.let { max -> ModelInfo("test-model", maxInput = max) }) }
    )
    private val claim = "- 说的是同一件事。[[A1|说的是同一件事]]"

    @Test fun stopsAtWhatTheModelCanRead() {
        val (result, loaded) = lengthy(limited(maxInput = 20_000), "1|一\n2|二\n3|三\n4|四\n5|五", claim)
        assertEquals("放得下的才算读过", listOf("文章/b", "文章/c"), result.picked.map { it.title })
        assertEquals("放不下就不再下载后面的", setOf("/b", "/c", "/d"), loaded.toSet())
        assertTrue(result.note!!, "资料已经达到模型一次能读的长度，没有读：文章/d、文章/f、文章/g" in result.note)
        assertTrue(result.note, "篇幅超过模型一次能读的长度，只用了开头部分：文章/c" in result.note)
        val sent = Tokens.of(kotlinx.serialization.json.Json.parseToJsonElement(requests.last()).toString())
        assertTrue("提示词、资料和回答合起来不能超过模型的上限：$sent", sent in 12_000..16_000)
    }

    @Test fun historyTakesItsShareOfTheWindow() {
        val old = Analysis("问", listOf(Section("旧", List(70) { Claim("以前说过的话".repeat(12), ClaimKind.FACT) })), emptyList(), emptyList(), "m", false)
        val (result, _) = lengthy(limited(maxInput = 20_000), "1|一\n2|二", claim, history = listOf(old))
        assertEquals("历史对话占了地方，资料就少读", listOf("文章/b"), result.picked.map { it.title })
        assertTrue("历史也算在内", Tokens.of(requests.last()) <= 16_000)
    }

    @Test fun anArticleThatIsTooLongIsCutAndSaysSo() {
        val (result, loaded) = lengthy(limited(maxInput = 20_000), claim, main = 400)
        assertTrue(result.note!!, "只用了开头部分：甲" in result.note && "没有再找相关文章" in result.note)
        assertEquals("放不下相关文章，就不问也不下载", 1, requests.size)
        assertEquals(emptyList<String>(), loaded)
        assertTrue("只有开头部分" in requests.single() && Tokens.of(requests.single()) <= 16_000)
    }

    @Test fun aSingleHugeParagraphStillGivesTheBeginning() {
        val analyst = ArticleAnalyst(AiClient(OkHttpClient()) { }, { _, _ -> emptyList() }, { emptyList() }) { null }
        replies += 200 to claim
        val page = AnalysisArticle("/a", "甲", "<p>${"说的是同一件事，".repeat(5000)}</p>")
        val result = runBlocking { analyst.analyse(limited(maxInput = 20_000), page, "速览", "概括", emptyList()) { } }
        assertEquals(1, result.claims.size)
        assertTrue(result.note!!, "只用了开头部分" in result.note)
    }

    @Test fun theUserCanLimitTheNumberOfArticles() {
        val (result, loaded) = lengthy(limited(limits = AiLimits(articles = 2)), "1|一\n2|二\n3|三", claim)
        assertEquals(listOf("文章/b", "文章/c"), result.picked.map { it.title })
        assertEquals(setOf("/b", "/c"), loaded.toSet())
        assertTrue("告诉模型只能挑几篇", "这次最多挑 2 篇" in requests[0])
        assertTrue(result.note!!, "已经参考了你设的上限 2 篇相关文章" in result.note)
    }

    @Test fun theUserCanLimitTheDepth() {
        val (result, _) = lengthy(limited(limits = AiLimits(depth = 1)), "1|一", claim)
        assertEquals("乙提到的戊不再问", 2, requests.size)
        assertTrue(result.note!!, "第 1 层" in result.note)
    }

    @Test fun theUserCanLimitTheRequests() {
        val (result, _) = lengthy(limited(limits = AiLimits(requests = 2)), "1|一", claim)
        assertEquals("一次挑选，一次写作", 2, requests.size)
        assertTrue(result.note!!, "请求次数到了你设的上限（2 次）" in result.note)
    }

    @Test fun roomIsKeptForTheSecondCheck() {
        lengthy(limited(limits = AiLimits(requests = 2)).copy(recheck = true), claim, "1|支持")
        assertEquals("只剩两次时留给写作和核对，不挑相关文章", listOf("test-model", "check-model"), requests.map(::modelOf))
    }

    @Test fun theUserCanLimitTheTokens() {
        val (result, _) = lengthy(limited(limits = AiLimits(tokens = 20_000)), "1|一\n2|二\n3|三", claim)
        assertTrue(result.note!!, "你设的 token 上限" in result.note)
        assertTrue("请求本身加上回答不超过上限", requests.sumOf { Tokens.of(it) } <= 20_000)
    }

    @Test fun nothingIsLimitedByDefault() = assertEquals(AiLimits(null, null, null, null), AiConfig().limits)

    /** 五页的文章，每页只链接到下一页；目录里漏了最后一页，第 1 页还有另一个网址。 */
    private fun fivePages(start: String): Pair<Analysis, List<String>> {
        val site = (0..4).associate { "/x/offset/$it" to "<p>这是第 ${it + 1} 页的内容。</p><a href=\"https://scp-wiki-cn.wikidot.com/x/offset/${it + 1}\">继续</a>" } +
            ("/x" to "<p>这是第 1 页的内容。</p><a href=\"https://scp-wiki-cn.wikidot.com/x/offset/1\">继续</a>")
        val loaded = java.util.Collections.synchronizedList(ArrayList<String>())
        val analyst = ArticleAnalyst(AiClient(OkHttpClient()) { }, { _, _ -> emptyList() }, { listOf("/x/offset/0", "/x/offset/1", "/x/offset/2") }) { link ->
            loaded += link
            site[link] ?: ""
        }
        replies += 200 to "- 最后一页有内容。[[E1|这是第 5 页的内容]]"
        val page = AnalysisArticle(start, "五页的文章", site.getValue(start))
        return runBlocking { analyst.analyse(config.copy(recheck = false), page, "速览", "概括", emptyList()) { } } to loaded
    }

    @Test fun readsEveryPageWhenEachOnlyLinksToTheNext() {
        val (result, loaded) = fivePages("/x")
        assertEquals(5, result.pages)
        val request = requests.single()
        assertTrue(request, listOf("A1 这是第 1 页", "B1 这是第 2 页", "C1 这是第 3 页", "D1 这是第 4 页", "E1 这是第 5 页").all { it in request })
        assertEquals("/x/offset/4", result.claims.single().citations.single().link)
        assertEquals("每个网址只取一次", loaded.distinct(), loaded)
        assertEquals("最后一页之后是空的，不算没取到", null, result.note)
    }

    @Test fun startingInTheMiddleReadsTheWholeArticle() {
        val (result, _) = fivePages("/x/offset/2")
        assertEquals(5, result.pages)
        assertTrue("正在读的这页是 A，其余按页码", listOf("A1 这是第 3 页", "B1 这是第 1 页", "C1 这是第 2 页", "D1 这是第 4 页").all { it in requests.single() })
    }

    @Test fun pickedArticlesAreReadWhole() {
        val site = mapOf("/y" to "<p>乙的第一页。</p><a href='/y/offset/1'>下</a>", "/y/offset/1" to "<p>乙的第二页。</p><a href='/y/offset/2'>下</a>", "/y/offset/2" to "<p>乙的第三页。</p>")
        val analyst = ArticleAnalyst(AiClient(OkHttpClient()) { }, { link, _ -> if (link == "/a") listOf(RelatedDoc("/y", "乙", 1)) else emptyList() }, { emptyList() }) { site[it] }
        replies += 200 to "1|前情"
        replies += 200 to "- 门是红色的。[[A1|一扇红色的门]]"
        val result = runBlocking { analyst.analyse(config.copy(recheck = false), article, "速览", "概括", emptyList()) { } }
        assertTrue("【D】《乙（第 3 页）》" in requests[1] && "D1 乙的第三页" in requests[1])
        assertEquals("一篇只算一篇", listOf("乙"), result.picked.map { it.title })
        assertEquals(1, result.pages)
    }

    @Test fun recognisesEveryWayOfPaging() {
        assertEquals(listOf(1, 1, 4, 2, 3, 3), listOf("/x", "/x/offset/0", "/x/offset/3", "/x/offset/01", "/x/p/3", "/x/offset/1/page3_limit/1").map(ArticlePages::number))
        assertEquals(setOf("/x"), listOf("/x", "/x/offset/3", "/x/p/2", "/x/offset/1/page3_limit/1").map(ArticlePages::base).toSet())
        assertEquals("/fragment:x/other", ArticlePages.base("/fragment:x/other"))
        val html = "<a href='/x/offset/01'>1</a><a onclick=\"go('/X/offset/2')\">2</a><a href='/x/order/rating'>排序</a><a href='/x-2/offset/5'>别的文章</a><a href='/x/offset/1/page2_limit/1#a'>节</a>"
        assertEquals(listOf("/x/offset/01", "/x/offset/2", "/x/offset/1/page2_limit/1"), ArticlePages.linked(html, "/x"))
    }

    @Test fun neverChecksWithAModelTheUserDidNotChoose() {
        replies += 200 to PICKS
        replies += 200 to answer
        val result = run(config.copy(check = null))
        assertEquals(2, requests.size)
        assertFalse(result.rechecked)
        assertTrue(result.note!!, "还没有选好核对用的模型" in result.note)
    }

    @Test fun checkModelMayComeFromAnotherProvider() {
        val other = config.copy(
            access = config.access + (AiProvider.ANTHROPIC to access.copy(key = "other-key", model = "unused")),
            check = CheckModel(AiProvider.ANTHROPIC, "checker")
        )
        val checking = other.checking()!!
        assertEquals(AiProvider.ANTHROPIC, checking.provider)
        assertEquals("other-key" to "checker", checking.current.let { it.key to it.model })
        assertEquals("分析用的模型不变", "test-model", other.current.model)
        assertEquals(null, other.copy(access = other.access + (AiProvider.ANTHROPIC to access.copy(key = ""))).checking())
    }

    @Test fun badPicksAreIgnored() {
        replies += 200 to "我觉得都可以"
        replies += 200 to answer
        val result = run(config.copy(recheck = false))
        assertEquals(emptyList<Picked>(), result.picked)
        assertTrue(result.note!!, "没有按格式挑选" in result.note)
        val pool = listOf(RelatedDoc("/x", "X", 1), RelatedDoc("/y", "Y", 1))
        assertEquals(listOf("/y"), RelatedPicker.parse("2|要紧\n7|编造", pool)!!.map { it.first.link })
        assertEquals(emptyList<Any>(), RelatedPicker.parse("无。", pool))
    }

    @Test fun picturesOnlyArticlesAreRefusedBeforeAnyRequest() {
        try {
            runBlocking { analyst.analyse(config, article.copy(link = "/pictures", html = "<img src='a.png'>"), "速览", "概括", emptyList()) { } }
            org.junit.Assert.fail()
        } catch (expected: AiException) {
            assertEquals(0, requests.size)
        }
    }

    @Test fun findsTheSentenceAroundAMention() {
        val text = "前".repeat(60) + "羞涩的人" + "后".repeat(60)
        val found = RelatedPicker.contexts(listOf("无关", text, "见SCP-096。"), LinkMention("/scp-096", "羞涩的人", 2))
        assertEquals(listOf("前".repeat(40) + "羞涩的人" + "后".repeat(40), "见SCP-096。"), found)
    }

    @Test fun storesResults() = runBlocking {
        replies += 200 to PICKS
        replies += 200 to answer
        val store = AnalysisStore(folder.root.resolve("ai"))
        val result = run(config.copy(recheck = false))
        store.save("/a", listOf(result))
        assertEquals(listOf(result), store.load("/a"))
        assertEquals(emptyList<Analysis>(), store.load("/b"))
        assertEquals(1, store.count())
        store.clear()
        assertEquals(0, store.count())
    }
}

private const val PICKS = "2|门的来历\n1|可能相关"
