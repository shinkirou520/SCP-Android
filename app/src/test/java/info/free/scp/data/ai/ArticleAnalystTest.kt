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
    private val pages = mapOf("/b" to "<p>乙文提到了红色的门。</p>")
    private val analyst = ArticleAnalyst(AiClient(OkHttpClient()) { }) { pages[it] }
    private val related = listOf(RelatedDoc("/gone", "没了", 2), RelatedDoc("/b", "乙", 1))

    @After fun stop() = server.stop(0)

    private fun run(config: AiConfig = this.config, history: List<Analysis> = emptyList()): Analysis = runBlocking {
        val docs = analyst.documents("/a", "甲", "<p>甲文里有一扇红色的门，门后是海。</p>", related)
        assertEquals("取不到的资料不占编号", listOf('A' to "甲", 'B' to "乙"), docs.map { it.letter to it.title })
        analyst.analyse(config, docs, "速览", "概括", history, listOf("没了")) { _, _ -> }
    }

    private val answer = "## 概况\n- 门是红色的。[[A1|一扇红色的门]][[B1|红色的门]]\n- 门后是沙漠。[[A1|门后是海]]\n- 有一条龙。[[A1|一条绿色的龙]]"

    @Test fun keepsOnlySupportedClaims() {
        replies += 200 to answer
        replies += 200 to "1|支持\n2|不支持|原文说门后是海"
        val result = run()
        assertEquals(listOf("门是红色的。"), result.claims.map { it.text })
        assertEquals(listOf("引文不足以支持：原文说门后是海", "引文在原文里找不到"), result.rejected.map { it.problem })
        assertTrue(result.rechecked)
        assertEquals("没能取到：没了", result.note)
        assertTrue("资料要进入请求", "A1 甲文里有一扇红色的门" in requests[0] && "B1 乙文提到了红色的门" in requests[0])
        assertFalse("引文对不上的不用再问模型", "有一条龙" in requests[1])
    }

    @Test fun failedRecheckKeepsTheAnswer() {
        replies += 200 to answer
        replies += 401 to ""
        val result = run()
        assertEquals(2, result.claims.size)
        assertFalse(result.rechecked)
        assertTrue(result.note!!, "第二次核对没有完成" in result.note)
    }

    @Test fun followUpsCarryOnlyCheckedClaims() {
        replies += 200 to answer
        val first = run(config.copy(recheck = false))
        assertEquals(1, requests.size)
        replies += 200 to "- 原文没有提到。"
        run(config.copy(recheck = false), listOf(first))
        assertTrue("门是红色的" in requests[1])
        assertFalse("一条龙" in requests[1])
    }

    @Test fun storesResults() = runBlocking {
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
