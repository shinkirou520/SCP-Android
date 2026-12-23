package info.free.scp.data.feed

import com.sun.net.httpserver.HttpServer
import info.free.scp.bean.FeedModel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

/** 表格结构照抄自中文站的列表页。 */
class FeedRepositoryTest {
    private fun page(rows: String) = """<html><body><a href="/nav">导航</a><div id="page-content">
        <table><tr><td>页面</td><td>评分</td><td>评论</td></tr></table><table><tr><th>页面</th><th>日期</th><th>评价</th></tr>$rows</table></div></body></html>"""

    private val created = """<tr><td><div><div><a href="/Golem">魔像 | 讲座</a></div><div class="_default"><img src="x.png"></div></div></td>
        <td><span class="odate time_1797946097">22 Dec 2026 13:28</span></td>
        <td><span id="u" class="rating-tag"></span><div><p><strong>发布者：</strong><span class="printuser"><a href="https://www.wikidot.com/user:info/ash109"><img alt="Ash109"></a><a href="https://www.wikidot.com/user:info/ash109">Ash109</a></span></p>
        <p><strong>评分：</strong>-15</p><p><strong>评论数：</strong>1</p></div></td></tr>"""
    private val translated = """<tr><td><a href="/exit-strategy">撤离计划</a></td><td><span class="odate">22 Dec 2026 18:30</span></td><td>4</td></tr>"""
    private val ranked = """<tr><td><a href="/scp-cn-2000">SCP-CN-2000</a></td><td>5845</td><td>519</td></tr>"""

    @Test
    fun rowsOfEveryListAreUnderstood() {
        assertEquals(listOf(FeedModel("魔像 | 讲座", "/golem", "22 Dec 2026 13:28", "Ash109", -15, 1)), FeedParser.rows(page(created)))
        // 翻译列表第三列是评论数，不是评分
        assertEquals(listOf(FeedModel("撤离计划", "/exit-strategy", "22 Dec 2026 18:30", comments = 4)), FeedParser.rows(page(translated)))
        assertEquals(listOf(FeedModel("SCP-CN-2000", "/scp-cn-2000", rating = 5845, comments = 519)), FeedParser.rows(page(ranked)))
    }

    @Test
    fun emptyListIsNotAFailureButOtherPagesAre() {
        assertEquals(emptyList<FeedModel>(), FeedParser.rows(page("")))
        assertNull(FeedParser.rows("<html><body><div id='page-content'>维护中</div></body></html>"))
        assertNull(FeedParser.rows("<html><body>维护中</body></html>"))
    }

    @Test
    fun pagesAreRequestedFromTheSite() {
        val asked = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") {
            asked += it.requestURI.path
            val busy = it.requestURI.path.endsWith("/all_p/3")
            val body = page(ranked).toByteArray()
            it.sendResponseHeaders(if (busy) 503 else 200, body.size.toLong())
            it.responseBody.use { out -> out.write(body) }
        }
        server.start()
        try {
            val site = "http://127.0.0.1:${server.address.port}"
            fun load(kind: FeedKind, page: Int) = runBlocking { FeedRepository.page(kind, page, OkHttpClient(), site) }
            assertEquals(1, load(FeedKind.TOP_ALL, 1).getOrThrow().size)
            assertEquals(1, load(FeedKind.TOP_GOI, 2).getOrThrow().size)
            assertTrue(load(FeedKind.TOP_ALL, 3).isFailure)
        } finally {
            server.stop(0)
        }
        assertEquals(
            listOf("/top-rated-pages", "/top-rated-pages/pagegoiformat_limit/1/all_range/-/goiformat_range/others/goiformat_p/2", "/top-rated-pages/all_p/3"),
            asked
        )
    }
}
