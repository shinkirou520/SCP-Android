package info.free.scp.data.detail

import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.bean.CommentModel
import info.free.scp.data.settings.WebCredentials
import info.free.scp.service.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.IOException

sealed interface CommentResult {
    data class Loaded(val comments: List<CommentModel>, val threadUrl: String, val pages: Int) : CommentResult
    data object None : CommentResult

    /** 中分讨论区只对登录成员开放。 */
    data class NeedsLogin(val threadUrl: String) : CommentResult
    data class Failed(val reason: String) : CommentResult
}

/** 从文章页找到讨论串，再解析讨论串页面。 */
internal class CommentRepository(
    private val client: OkHttpClient,
    private val credentials: () -> WebCredentials,
    private val site: String = SCP_SITE_URL
) {
    suspend fun load(link: String): CommentResult = guarded {
        val thread = CommentParser.thread(fetch(site + "/" + DetailLinkResolver.toSitePath(link)))
        when {
            thread == null -> CommentResult.Failed("这个页面没有讨论区入口")
            thread.count == 0 -> CommentResult.None
            else -> thread(site + thread.path, 1)
        }
    }

    suspend fun loadPage(threadUrl: String, page: Int): CommentResult = guarded { thread(threadUrl, page) }

    private suspend fun thread(threadUrl: String, page: Int): CommentResult {
        val html = fetch(if (page > 1) "$threadUrl/p/$page" else threadUrl)
        if (!CommentParser.isThread(html)) return CommentResult.NeedsLogin(threadUrl)
        val comments = CommentParser.comments(html)
        return if (comments.isEmpty()) CommentResult.None
        else CommentResult.Loaded(comments, threadUrl, CommentParser.pageCount(html))
    }

    private suspend fun guarded(block: suspend () -> CommentResult): CommentResult = try {
        withContext(Dispatchers.IO) { block() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        CommentResult.Failed("没能连上讨论区，请稍后重试")
    }

    private suspend fun fetch(url: String): String {
        val saved = credentials()
        val request = Request.Builder().url(url).apply {
            if (saved.cookie.isNotBlank()) header("Cookie", saved.cookie)
            if (saved.userAgent.isNotBlank()) header("User-Agent", saved.userAgent)
        }.build()
        return client.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw IOException("服务器返回 ${response.code}")
            response.body.string()
        }
    }
}

internal data class CommentThread(val path: String, val count: Int?)

internal object CommentParser {
    private val countPattern = Regex("[(（](\\d+)[)）]")

    fun thread(html: String): CommentThread? {
        val document = Jsoup.parse(html)
        val button = document.selectFirst("#discuss-button")
            ?: document.select("a[href^=/forum/t-]").firstOrNull { it.text().startsWith("讨论") }
            ?: return null
        val path = button.attr("href").takeIf { it.startsWith("/forum/") } ?: return null
        return CommentThread(path, countPattern.find(button.text())?.groupValues?.get(1)?.toIntOrNull())
    }

    /** 未登录时返回的是“私有内容”页，没有讨论串容器。 */
    fun isThread(html: String): Boolean = Jsoup.parse(html).selectFirst("#thread-container-posts, #thread-container") != null

    fun pageCount(html: String): Int =
        Jsoup.parse(html).select(".pager a[href*=/p/]").mapNotNull { it.text().trim().toIntOrNull() }.maxOrNull() ?: 1

    fun comments(html: String): List<CommentModel> =
        Jsoup.parse(html).select("#thread-container-posts > div.post-container").mapNotNull(::comment)

    private fun comment(container: Element): CommentModel? {
        val content = container.selectFirst("div.content") ?: return null
        val replies = container.select("> div.post-container").mapNotNull(::comment)
        content.select("blockquote").remove() // 引用的原文不重复显示
        content.select("p, li, div").after("\n")
        return CommentModel(
            comment = content.wholeText().lines().joinToString("\n") { it.trim() }.replace(Regex("\n{3,}"), "\n\n").trim(),
            title = container.selectFirst("div.title")?.text().orEmpty(),
            username = container.selectFirst("span.printuser")?.text().orEmpty(),
            time = container.selectFirst("span.odate")?.text().orEmpty(),
            reply = replies
        )
    }
}
