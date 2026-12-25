package info.free.scp.data.detail

import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.bean.CommentModel
import info.free.scp.data.settings.WebCredentials
import info.free.scp.service.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.IOException
import java.util.UUID

sealed interface CommentResult {
    /** [total] 是文章页上写的评论总数。 */
    data class Loaded(val comments: List<CommentModel>, val threadUrl: String, val pages: Int, val total: Int? = null) : CommentResult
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
            else -> firstPage(site + thread.path, thread.count)
        }
    }

    /**
     * 第二页起只能走网站自己翻页用的接口：讨论串的网址后面加页码，返回的仍然是第一页。
     * 接口要求 Cookie 和表单里带同一个 wikidot_token7。
     */
    suspend fun loadPage(threadUrl: String, page: Int): CommentResult = guarded {
        val thread = CommentParser.threadId(threadUrl) ?: return@guarded CommentResult.Failed("讨论区地址不正确")
        val saved = credentials().cookie
        val token = CommentParser.token(saved) ?: UUID.randomUUID().toString().replace("-", "")
        val form = FormBody.Builder().add("moduleName", "forum/ForumViewThreadPostsModule").add("t", thread).add("pageNo", "$page")
            .add("callbackIndex", "0").add("wikidot_token7", token).build()
        val cookie = if (CommentParser.token(saved) != null) saved else listOf(saved, "wikidot_token7=$token").filter { it.isNotBlank() }.joinToString("; ")
        val html = CommentParser.moduleBody(fetch("$site/ajax-module-connector.php", cookie, form))
        val comments = html?.let(CommentParser::comments).orEmpty()
        if (html == null || comments.isEmpty()) CommentResult.Failed("讨论区没有返回第 $page 页")
        else CommentResult.Loaded(comments, threadUrl, CommentParser.pageCount(html))
    }

    private suspend fun firstPage(threadUrl: String, total: Int?): CommentResult {
        val html = fetch(threadUrl)
        if (!CommentParser.isThread(html)) return CommentResult.NeedsLogin(threadUrl)
        val comments = CommentParser.comments(html)
        return if (comments.isEmpty()) CommentResult.None
        else CommentResult.Loaded(comments, threadUrl, CommentParser.pageCount(html), total)
    }

    private suspend fun guarded(block: suspend () -> CommentResult): CommentResult = try {
        withContext(Dispatchers.IO) { block() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        CommentResult.Failed("没能连上讨论区，请稍后重试")
    }

    private suspend fun fetch(url: String, cookie: String = credentials().cookie, form: RequestBody? = null): String {
        val userAgent = credentials().userAgent
        val request = Request.Builder().url(url).apply {
            if (cookie.isNotBlank()) header("Cookie", cookie)
            if (userAgent.isNotBlank()) header("User-Agent", userAgent)
            if (form != null) post(form)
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

    fun threadId(threadUrl: String): String? = Regex("/forum/t-(\\d+)").find(threadUrl)?.groupValues?.get(1)

    fun token(cookie: String): String? =
        cookie.split(';').map { it.trim() }.firstOrNull { it.startsWith("wikidot_token7=") }?.substringAfter('=')?.ifBlank { null }

    /** 翻页接口返回 JSON，评论的 HTML 在 body 里。 */
    fun moduleBody(answer: String): String? = try {
        val root = Json.parseToJsonElement(answer) as? JsonObject
        (root?.get("body") as? JsonPrimitive)?.contentOrNull?.takeIf { (root["status"] as? JsonPrimitive)?.contentOrNull == "ok" }
    } catch (_: IllegalArgumentException) {
        null
    }

    /** 页码按钮是脚本链接（`updateList(2)`），当前页没有链接。 */
    fun pageCount(html: String): Int {
        val pager = Jsoup.parse(html).selectFirst(".pager") ?: return 1
        val linked = pager.select("a[onclick]").mapNotNull { pageLink.find(it.attr("onclick"))?.groupValues?.get(1)?.toIntOrNull() }
        return (linked + listOfNotNull(pager.selectFirst(".current")?.text()?.trim()?.toIntOrNull())).maxOrNull() ?: 1
    }

    private val pageLink = Regex("updateList\\((\\d+)\\)")

    /** 第一页的评论在容器里，翻页接口返回的没有这层容器。 */
    fun comments(html: String): List<CommentModel> {
        val document = Jsoup.parse(html)
        return (document.selectFirst("#thread-container-posts") ?: document.body()).select("> div.post-container").mapNotNull(::comment)
    }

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
