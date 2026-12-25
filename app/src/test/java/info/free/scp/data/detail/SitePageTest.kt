package info.free.scp.data.detail

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class SitePageTest {
    private val page = """<html><head><style>.theme{}</style></head><body><div id="page-title"> SCP-6000 </div>
        <div id="page-content"><style>.inner{}</style><p>第二页  正文</p><script>author()</script></div>
        <div class="page-tags"><span><a href="/x">原创</a><a href="/y">_cc</a><a href="/z">keter</a></span></div></body></html>"""
    private val asked = mutableListOf<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") {
            val path = it.requestURI.path
            asked += path
            val (code, body) = when (path) {
                "/scp-6000/offset/1" -> 200 to page
                "/adult:x" -> 200 to "<html><body><div id='page-title'>内容警告</div><div id='page-content'>\n </div></body></html>"
                "/picture-only" -> 200 to "<html><body><div id='page-content'><p><img src='a.png'></p></div></body></html>"
                "/busy" -> 503 to "busy"
                "/login" -> 200 to "<html><body>请登录</body></html>"
                else -> 404 to page
            }
            val bytes = body.toByteArray()
            it.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            it.sendResponseHeaders(code, bytes.size.toLong())
            it.responseBody.use { out -> out.write(bytes) }
        }
        start()
    }
    private val kept = mutableListOf<String>()
    private val site = SitePage(OkHttpClient(), "http://127.0.0.1:${server.address.port}") { link, _ -> kept += link }

    @After
    fun stop() = server.stop(0)

    @Test
    fun pageTurnsIntoAnArticle() {
        val hit = runBlocking { site.load("/scp-6000/offset/1") } as DetailReadResult.Hit
        assertEquals("""<div id="page-content"><p>第二页  正文</p><script>author()</script></div>""", hit.html)
        assertEquals("SCP-6000", hit.title)
        assertEquals(listOf("原创", "keter"), parseTags(hit.tags))
        assertEquals(listOf("/scp-6000/offset/1"), kept)
    }

    @Test
    fun onlyA404MeansThePageDoesNotExist() = runBlocking {
        assertEquals(DetailReadResult.NotFound, site.load("/nothing"))
        assertEquals(DetailReadResult.Failed, site.load("/busy"))
        assertEquals(DetailReadResult.Failed, site.load("/login"))
        server.stop(0)
        assertEquals(DetailReadResult.Failed, site.load("/scp-6000/offset/1"))
        assertTrue(kept.isEmpty())
    }

    @Test
    fun pageWithoutContentIsNotAnArticle() = assertNull(SitePage.parse("<html><body></body></html>"))

    /** 成人内容页只有标题，正文是空的；只有图片的文章不算空。 */
    @Test
    fun pageWithoutPublicTextIsMissing() = runBlocking {
        assertEquals(DetailReadResult.Missing, site.load("/adult:x"))
        assertTrue(site.load("/picture-only") is DetailReadResult.Hit)
    }
}
