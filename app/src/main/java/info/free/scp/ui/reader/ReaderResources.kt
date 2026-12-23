package info.free.scp.ui.reader

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import info.free.scp.service.MediaCache
import okhttp3.CacheControl
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap

/** 文章里的图片、字体和样式表改由 [MediaCache] 提供。在 WebView 的后台线程上调用。 */
internal object ReaderResources {
    private val fontFile = Regex("\\.(woff2?|ttf|otf)$", RegexOption.IGNORE_CASE)
    private val imageFile = Regex("\\.(png|jpe?g|gif|webp|svg|avif|bmp)$", RegexOption.IGNORE_CASE)

    private val unreachable = ConcurrentHashMap<String, Long>()
    private const val RETRY_AFTER = 10 * 60_000L

    fun open(web: WebResourceRequest): WebResourceResponse? {
        val url = web.url.toString()
        val headers = web.requestHeaders.orEmpty()
        if (web.method != "GET" || !wanted(url, headers["Accept"])) return null
        val call = Request.Builder().url(url)
        for (name in listOf("Accept", "Referer", "User-Agent", "Origin")) headers[name]?.let { call.header(name, it) }
        val request = call.build()
        val isStyle = headers["Accept"].orEmpty().startsWith("text/css")
        if (!isStyle) return MediaCache.open(request)?.let(::answer) ?: unavailable()
        // 同一个连不上的地方不用每篇都等一次
        val host = request.url.host
        if (System.currentTimeMillis() - (unreachable[host] ?: 0) < RETRY_AFTER) {
            return MediaCache.open(request.newBuilder().cacheControl(CacheControl.FORCE_CACHE).build())
                ?.takeIf { it.isSuccessful }?.let(::answer) ?: unavailable()
        }
        return MediaCache.open(request, MediaCache.impatient)?.let(::answer)
            ?: unavailable().also { unreachable[host] = System.currentTimeMillis() }
    }

    internal fun wanted(url: String, accept: String?): Boolean {
        if (!url.startsWith("https://")) return false
        val path = url.substringBefore('?').substringBefore('#')
        return accept.orEmpty().let { it.startsWith("image/") || it.startsWith("text/css") } ||
            fontFile.containsMatchIn(path) || imageFile.containsMatchIn(path)
    }

    private fun answer(response: Response): WebResourceResponse {
        val type = response.body.contentType()
        return WebResourceResponse(
            type?.let { "${it.type}/${it.subtype}" }, type?.charset()?.name(), response.code,
            response.message.ifEmpty { if (response.isSuccessful) "OK" else "Error" }, // HTTP/2 没有原因短语，WebView 又不接受空的
            response.headers.toMap(), response.body.byteStream()
        )
    }

    /** 直接答复“取不到”。交还给 WebView 会让它再等一轮超时，连不上的样式表能把整页卡住。 */
    private fun unavailable() =
        WebResourceResponse("text/plain", "utf-8", 504, "Unavailable", emptyMap(), ByteArrayInputStream(ByteArray(0)))
}
