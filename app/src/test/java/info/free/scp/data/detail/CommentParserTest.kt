package info.free.scp.data.detail

import com.sun.net.httpserver.HttpServer
import info.free.scp.data.settings.WebCredentials
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class CommentParserTest {
    @Test
    fun findsTheDiscussionOfADocument() {
        assertEquals(CommentThread("/forum/t-1084741/scp-173", 523),
            CommentParser.thread("<a href=\"/forum/t-1084741/scp-173\" id=\"discuss-button\">讨论 (523)</a>"))
        assertNull(CommentParser.thread("<a id=\"discuss-button\" href=\"javascript:;\">讨论</a>"))
        assertNull(CommentParser.thread("<p>没有讨论区</p>"))
    }

    @Test
    fun privatePageIsNotAThread() {
        assertFalse(CommentParser.isThread("<div id=\"page-content\">私有内容</div>"))
        assertTrue(CommentParser.isThread(thread))
    }

    @Test
    fun parsesNestedRepliesWithoutQuotedText() {
        val comments = CommentParser.comments(thread)
        assertEquals(listOf("甲", "丙"), comments.map { it.username })
        assertEquals("第一行\n第二行", comments[0].comment)
        assertEquals("01 Jan 2024", comments[0].time)
        assertEquals("乙", comments[0].reply.single().username)
        assertEquals("同意", comments[0].reply.single().comment)
        assertEquals(3, CommentParser.pageCount(thread))
    }

    /** 第二页起由翻页接口返回，要带登录状态和两处一致的 token。 */
    @Test
    fun loadsLaterPagesThroughTheSitesOwnPager() = runBlocking {
        val forms = ArrayList<String>()
        val cookies = ArrayList<String?>()
        val server = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        server.createContext("/") { exchange ->
            val form = exchange.requestBody.readBytes().decodeToString()
            val answer = when (exchange.requestURI.path) {
                "/scp-173" -> "<a href=\"/forum/t-1084741/scp-173\" id=\"discuss-button\">讨论 (4)</a>"
                "/ajax-module-connector.php" -> {
                    forms += form
                    cookies += exchange.requestHeaders.getFirst("Cookie")
                    val body = JsonPrimitive(pager(3, 1, 2) + "<div class=\"post-container\">${post("丁", "<p>第三页</p>")}</div>")
                    if ("pageNo=3" in form) """{"status":"ok","body":$body}""" else """{"status":"no_permission","message":"no"}"""
                }
                else -> thread
            }.toByteArray()
            exchange.sendResponseHeaders(200, answer.size.toLong())
            exchange.responseBody.use { it.write(answer) }
        }
        server.start()
        try {
            var cookie = "WIKIDOT_SESSION_ID=s; wikidot_token7=abc"
            val comments = CommentRepository(OkHttpClient(), { WebCredentials(cookie, "") }, "http://localhost:${server.address.port}")
            val first = comments.load("/scp-173") as CommentResult.Loaded
            assertEquals(3 to 4, first.pages to first.total)
            val third = comments.loadPage(first.threadUrl, 3) as CommentResult.Loaded
            assertEquals("第三页", third.comments.single().comment)
            assertEquals("最后一页是当前页，没有链接", 3, third.pages)
            assertTrue(forms[0], "t=1084741" in forms[0] && "wikidot_token7=abc" in forms[0])
            assertEquals(cookie, cookies[0])
            assertTrue("取不到要报失败，不能当成没有了", comments.loadPage(first.threadUrl, 2) is CommentResult.Failed)
            cookie = "WIKIDOT_SESSION_ID=s"
            comments.loadPage(first.threadUrl, 3)
            val token = forms.last().substringAfter("wikidot_token7=")
            assertEquals("Cookie 里没有 token 时补上同一个", "WIKIDOT_SESSION_ID=s; wikidot_token7=$token", cookies.last())
        } finally {
            server.stop(0)
        }
    }

    /** 网站真实的写法：页码是脚本链接，当前页只有文字。 */
    private fun pager(current: Int, vararg others: Int) = "<div class=\"pager\"><span class=\"pager-no\">page $current</span><span class=\"current\">$current</span>" +
        others.joinToString("") { "<span class=\"target\"><a href=\"javascript:;\" onclick=\"WIKIDOT.modules.ForumViewThreadPostsModule.listeners.updateList($it)\">$it</a></span>" } + "</div>"

    private fun post(user: String, body: String) = """
        <div class="post"><div class="long"><div class="head"><div class="title">Re: x</div>
        <div class="info"><span class="printuser"><a href="#">$user</a></span> <span class="odate">01 Jan 2024</span></div></div>
        <div class="content">$body</div></div></div>"""

    private val thread = """<div id="thread-container"><div id="thread-container-posts" style="display: none">${pager(1, 2, 3)}
        <div class="post-container">${post("甲", "<p>第一行<br>第二行</p>")}
          <div class="post-container">${post("乙", "<blockquote><p>第一行</p></blockquote><p>同意</p>")}</div></div>
        <div class="post-container">${post("丙", "<p>路过</p>")}</div></div></div>"""
}
