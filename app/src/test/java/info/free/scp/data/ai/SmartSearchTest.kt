package info.free.scp.data.ai

import com.sun.net.httpserver.HttpServer
import info.free.scp.SCPConstants.ScpType
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.Category
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class SmartSearchTest {
    @Test fun readsThePlan() {
        val plan = SearchFormat.plan(
            "标签：逆模因、Keter，不存在的标签\n- 排除: 搞笑\n**关键词**：遗忘、忘\n编号：SCP-055、scp-cn-1000、某篇\n范围：SCP-CN 系列、瞎写\n说明：略",
            setOf("逆模因", "keter", "搞笑")
        )
        assertEquals(listOf("逆模因", "keter"), plan.tags)
        assertEquals(listOf("搞笑"), plan.excluded)
        assertEquals(listOf("遗忘", "不存在的标签"), plan.words)
        assertEquals(listOf("/scp-055", "/scp-cn-1000"), plan.numbers)
        assertEquals(listOf(Category.SERIES_CN), plan.categories)
        assertTrue(SearchFormat.plan("我不明白", emptySet()).isEmpty)
    }

    private fun entry(link: String, type: Int = ScpType.SAVE_SERIES) = CatalogEntry(link.hashCode(), 0, "标题$link", link, type, snippet = "摘要$link")

    @Test fun hitsAlwaysComeFromTheCatalogue() {
        val all = listOf(entry("/a"), entry("/b"))
        val hits = SearchFormat.hits("2|很像\n9|编造的\n2|重复\n无\n1 ｜ 也行", all)
        assertEquals(listOf("/b" to "很像", "/a" to "也行"), hits.map { it.entry.link to it.reason })
        assertEquals(1, SearchFormat.hits("2|很像\n1|还没写", all, complete = false).size)
    }

    private val requests = ArrayList<String>()
    private val replies = ArrayDeque<String>()
    private val server = HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
        createContext("/") { exchange ->
            requests += exchange.requestBody.readBytes().decodeToString()
            val bytes = """data: {"choices":[{"delta":{"content":${kotlinx.serialization.json.JsonPrimitive(replies.removeFirst())}}}]}""".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    @After fun stop() = server.stop(0)

    private open class FakeCatalog : SmartCatalog {
        var tagQueries = 0
        val entries = listOf("/both", "/tagged", "/joke", "/titled", "/scp-055").map { CatalogEntry(it.hashCode(), 0, "标题$it", it, ScpType.SAVE_SERIES, snippet = "摘要") } +
            CatalogEntry(9, 0, "故事", "/tale", ScpType.SAVE_TALES)
        override suspend fun tags() = mapOf("逆模因" to 500, "搞笑" to 900, "冷门" to 3)
        override suspend fun tagsOf(links: List<String>) = links.associateWith { listOf("逆模因") }.also { tagQueries++ }
        override suspend fun linksOf(types: Set<Int>) = entries.filter { it.type in types }.map { it.link }.toSet()
        override suspend fun taggedWith(tag: String) = when (tag) {
            "逆模因" -> mapOf("/tagged" to 900, "/both" to 1, "/joke" to 5, "/tale" to 5)
            else -> mapOf("/joke" to 5)
        }
        override suspend fun titled(word: String) = mapOf("/both" to 1, "/titled" to 1)
        override suspend fun described(word: String) = emptyMap<String, Int>()
        override suspend fun inBody(word: String) = emptyList<String>()
        override suspend fun byLinks(links: List<String>) = links.mapNotNull { link -> entries.firstOrNull { it.link == link } }
    }

    @Test fun searchesTheCatalogueBetweenTwoRequests() = runBlocking {
        val access = AiAccess("key", "http://localhost:${server.address.port}", "search-model")
        val config = AiConfig(AiProvider.OPENAI, AiProvider.entries.associateWith { access })
        replies += "标签：逆模因\n排除：搞笑\n关键词：遗忘\n编号：SCP-055、SCP-9999\n范围：SCP 系列"
        replies += "2|标题和标签都对得上\n1|编号吻合"
        val stages = ArrayList<SmartStage>()
        val catalog = FakeCatalog()
        val result = SmartSearch(AiClient(OkHttpClient()) { }, catalog).search(config, "看过就忘的怪物") { stages += it.stage }
        assertEquals("点名的在前，其余按命中条件排列；排除的、范围外的、不存在的都不在", 4, result.candidates)
        assertEquals(listOf("/both", "/scp-055"), result.hits.map { it.entry.link })
        assertEquals(listOf(SmartStage.PLANNING, SmartStage.LOOKING, SmartStage.RANKING), stages.distinct())
        assertTrue("看过就忘的怪物" in requests[0] && "看过就忘的怪物" in requests[1])
        assertFalse("冷门标签不进提示词", "冷门" in requests[0])
        assertEquals("标签一次查完，不逐篇查", 1, catalog.tagQueries)
    }

    @Test fun theChosenCategoryIsNotCrowdedOutByOthers() = runBlocking {
        val access = AiAccess("key", "http://localhost:${server.address.port}", "search-model")
        val config = AiConfig(AiProvider.OPENAI, AiProvider.entries.associateWith { access })
        // 1000 篇故事评分都更高，读者要的是 SCP 系列
        val all = (1..1000).map { CatalogEntry(it, it, "故事 $it", "/tale-$it", ScpType.SAVE_TALES) } + (1..70).map { CatalogEntry(2000 + it, it, "SCP $it", "/scp-$it", ScpType.SAVE_SERIES) }
        val catalog = object : FakeCatalog() {
            override suspend fun taggedWith(tag: String) = all.shuffled().associate { it.link to if (it.type == ScpType.SAVE_TALES) 400 else 3 }
            override suspend fun titled(word: String) = emptyMap<String, Int>()
            override suspend fun linksOf(types: Set<Int>) = all.filter { it.type in types }.map { it.link }.toSet()
            override suspend fun byLinks(links: List<String>) = links.mapNotNull { link -> all.firstOrNull { it.link == link } }
        }
        val prompts = List(2) {
            replies += "标签：逆模因\n范围：SCP 系列"
            replies += "1|符合"
            assertEquals(60, SmartSearch(AiClient(OkHttpClient()) { }, catalog).search(config, "找一篇") { }.candidates)
            requests.last()
        }
        assertEquals("分数都相同时顺序也固定", prompts[0], prompts[1])
    }
}
