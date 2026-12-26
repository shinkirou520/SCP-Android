package info.free.scp.data.detail

import info.free.scp.service.HttpManager
import info.free.scp.service.await
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** 中文站的一个网页。[text] 只在成功时有内容。 */
internal class SiteResponse(val code: Int, val text: String?)

/** 同一个键同时只做一次：几处都在等时共用结果，全都不等了才取消。 */
internal class SharedWork<T>(private val scope: CoroutineScope) {
    private class Entry<T>(val work: Deferred<T>, var waiting: Int = 0)

    private val running = HashMap<String, Entry<T>>()

    suspend fun get(key: String, load: suspend () -> T): T {
        val entry = synchronized(running) {
            running.getOrPut(key) { Entry(scope.async { load() }) }.also { it.waiting++ }
        }
        try {
            return entry.work.await()
        } finally {
            synchronized(running) {
                if (--entry.waiting == 0) {
                    if (running[key] === entry) running.remove(key)
                    entry.work.cancel()
                }
            }
        }
    }
}

/** 正文、标签和作者样式都来自同一个网页，经过这里取，同时要用时只下载一次。 */
internal object SitePageSource {
    private const val MAX_PAGE = 16L * 1024 * 1024
    private val requests = SharedWork<SiteResponse>(CoroutineScope(SupervisorJob() + Dispatchers.IO))

    /** 断网等失败时抛出 IOException，网址不合法时抛出 IllegalArgumentException。 */
    suspend fun load(url: String, client: OkHttpClient = HttpManager.client): SiteResponse = requests.get(url) {
        client.newCall(Request.Builder().url(url).build()).await().use { response ->
            if (!response.isSuccessful) return@use SiteResponse(response.code, null)
            // 宁可算作失败，也不能把截断的正文当成完整的给人看
            if (response.body.source().request(MAX_PAGE)) throw IOException("Page is too large")
            SiteResponse(response.code, response.body.string())
        }
    }
}
