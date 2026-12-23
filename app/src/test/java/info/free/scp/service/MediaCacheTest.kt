package info.free.scp.service

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress

class MediaCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun answer(code: Int, type: String) = MediaCache.keepLonger(
        Response.Builder().request(Request.Builder().url("https://x/").build()).protocol(Protocol.HTTP_1_1).code(code).message("")
            .header("Content-Type", type).header("Cache-Control", "no-cache").header("Vary", "*").header("Set-Cookie", "a=b").build()
    )

    @Test
    fun picturesStayForAYearAndDropWhatPreventsCaching() {
        val image = answer(200, "image/png")
        assertEquals("public, max-age=31536000", image.header("Cache-Control"))
        assertNull(image.header("Vary"))
        assertNull(image.header("Set-Cookie"))
        assertEquals("public, max-age=604800", answer(200, "text/css; charset=utf-8").header("Cache-Control"))
        assertEquals("public, max-age=2592000", answer(302, "text/html").header("Cache-Control"))
    }

    @Test
    fun seenPicturesOpenOffline() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/old") { it.responseHeaders.add("Location", "/a.png"); it.sendResponseHeaders(302, -1); it.close() }
        server.createContext("/a.png") {
            it.responseHeaders.add("Content-Type", "image/png")
            it.responseHeaders.add("Cache-Control", "no-store")
            it.sendResponseHeaders(200, 3)
            it.responseBody.use { body -> body.write(byteArrayOf(1, 2, 3)) }
        }
        server.start()
        val site = "http://127.0.0.1:${server.address.port}"
        val client = MediaCache.keeping(OkHttpClient(), folder.newFolder())
        fun get(path: String) = MediaCache.open(Request.Builder().url(site + path).build(), client)?.use { it.body.bytes().size }
        assertEquals(3, get("/old"))
        server.stop(0)
        client.connectionPool.evictAll()
        assertEquals(3, get("/old"))
        assertEquals(3, get("/a.png"))
        assertNull(get("/never-seen.png"))
    }

    @Test
    fun errorsAndPagesAreLeftAlone() {
        assertEquals("no-cache", answer(404, "image/png").header("Cache-Control"))
        assertEquals("no-cache", answer(200, "text/html").header("Cache-Control"))
    }
}
