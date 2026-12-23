package info.free.scp.service

import info.free.scp.ScpApplication
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 文章里的图片、字体和样式表。看过的都留在磁盘上，离线也能显示；
 * 站点给的缓存时间很短或没有，这里统一改长。放在缓存目录，空间不足时系统会自动清理。
 */
object MediaCache {
    private const val LIMIT = 300L * 1024 * 1024

    val client: OkHttpClient by lazy { keeping(HttpManager.client, File(ScpApplication.context.cacheDir, "media")) }

    internal fun keeping(base: OkHttpClient, directory: File): OkHttpClient = base.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .cache(Cache(directory, LIMIT))
        .addNetworkInterceptor(Interceptor { keepLonger(it.proceed(it.request())) })
        .build()

    /** 样式表会挡住首屏，连不上的（比如外站字体）很快放弃。 */
    val impatient: OkHttpClient by lazy { client.newBuilder().callTimeout(4, TimeUnit.SECONDS).build() }

    /** 先查磁盘，过期了再问网络；网络不通时过期的也照用。两边都没有时为 null。 */
    fun open(request: Request, client: OkHttpClient = this.client): Response? = try {
        client.newCall(request).execute()
    } catch (_: IOException) {
        try {
            client.newCall(request.newBuilder().cacheControl(CacheControl.FORCE_CACHE).build()).execute()
                .let { if (it.isSuccessful) it else { it.close(); null } }
        } catch (_: IOException) {
            null
        }
    }

    internal fun keepLonger(response: Response): Response {
        if (!response.isSuccessful && !response.isRedirect) return response
        val type = response.header("Content-Type").orEmpty()
        val days = when {
            response.isRedirect -> 30 // 不缓存跳转的话，离线时后面的图也找不到
            type.startsWith("image/") || "font" in type -> 365
            type.startsWith("text/css") -> 7 // 作者偶尔会改主题
            else -> return response
        }
        return response.newBuilder()
            .header("Cache-Control", "public, max-age=${days * 86_400}")
            .removeHeader("Pragma").removeHeader("Expires").removeHeader("Vary").removeHeader("Set-Cookie")
            .build()
    }
}
