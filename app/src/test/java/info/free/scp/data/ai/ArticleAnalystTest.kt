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
            val bytes = """data: {"choices":[{"delta":{"content":${kotlinx.serialization.json.JsonPrimitive(text)}}}]}""".toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val access = AiAccess("key", "http://localhost:${server.address.port}", "test-model")
    private val config = AiConfig(AiProvider.OPENAI, AiProvider.entries.associateWith { access })
    private val pages = mapOf(
        "/a/offset/1" to "<p>甲文第二页，钥匙在乙的手里。</p>", "/b" to "<p>乙文提到了红色的门。</p>", "/c" to "<p>丙文写了海的来历。</p>"
    )
    private val mentioned = mapOf(
        "/a" to listOf(RelatedDoc("/a/offset/1", "本文第 2 页", 1, page = true), RelatedDoc("/gone", "没了", 2), RelatedDoc("/b", "乙", 1), RelatedDoc("/d", "丁", 1)),
        "/b" to listOf(RelatedDoc("/a", "甲", 3), RelatedDoc("/d", "丁", 1), RelatedDoc("/c", "丙", 2, contexts = listOf("海来自丙")))
    )
    private val analyst = ArticleAnalyst(AiClient(OkHttpClient()) { }, { link, _ -> mentioned[link].orEmpty() }) { pages[it] }
    private val article = AnalysisArticle("/a", "甲", "<p>甲文里有一扇红色的门，门后是海。</p>")

    @After fun stop() = server.stop(0)

    private fun run(config: AiConfig = this.config, history: List<Analysis> = emptyList(), onStage: (AnalysisStage) -> Unit = {}): Analysis = runBlocking {
        analyst.analyse(config, article, "速览", "概括", history) { stage, _ -> onStage(stage) }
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
        assertEquals("没能取到：没了", result.note)
        assertTrue("分页不用挑，一定读", "B1 甲文第二页" in requests[1])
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
        replies += 200 to answer
        val stages = ArrayList<AnalysisStage>()
        val result = run(config.copy(recheck = false, reach = Reach.DEEP)) { if (stages.lastOrNull() != it) stages += it }
        assertEquals(listOf("乙", "丙"), result.picked.map { it.title })
        assertTrue("海来自丙" in requests[1])
        assertFalse("正在读的和第一轮没挑的不再问", "丁" in requests[1] || "1. 甲" in requests[1])
        assertTrue("D1 丙文写了海的来历" in requests[2])
        assertEquals(
            listOf(AnalysisStage.READING, AnalysisStage.PICKING, AnalysisStage.READING, AnalysisStage.PICKING, AnalysisStage.READING, AnalysisStage.THINKING, AnalysisStage.WRITING),
            stages
        )
    }

    @Test fun badPicksAreIgnored() {
        replies += 200 to "我觉得都可以"
        replies += 200 to answer
        val result = run(config.copy(recheck = false))
        assertEquals(emptyList<Picked>(), result.picked)
        assertTrue(result.note!!, "没有按格式挑选" in result.note)
        val pool = listOf(RelatedDoc("/x", "X", 1), RelatedDoc("/y", "Y", 1))
        assertEquals(listOf("/y"), RelatedPicker.parse("2|要紧\n7|编造\n1|多余", pool, 1)!!.map { it.first.link })
        assertEquals(emptyList<Any>(), RelatedPicker.parse("无。", pool, 3))
    }

    @Test fun picturesOnlyArticlesAreRefusedBeforeAnyRequest() {
        try {
            runBlocking { analyst.analyse(config, article.copy(html = "<img src='a.png'>"), "速览", "概括", emptyList()) { _, _ -> } }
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
