package info.free.scp.data.detail

import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.service.HttpManager
import info.free.scp.service.await
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.IOException

/**
 * 直接从中文站的页面取正文。正文接口没有收录 001 提案、作者页、指南、系列目录，
 * 也不认识 `/scp-6000/offset/1` 这样的分页链接。页面是否存在也只有中文站说了算。
 */
internal class SitePage(
    private val client: OkHttpClient = HttpManager.client,
    private val site: String = SCP_SITE_URL,
    private val onPage: suspend (link: String, page: String) -> Unit = AuthorStyles::keep
) {
    suspend fun load(link: String): DetailReadResult = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url("$site/${DetailLinkResolver.toApiPath(link)}").build()
            val page = client.newCall(request).await().use { response ->
                when {
                    response.code == 404 -> return@withContext DetailReadResult.NotFound
                    !response.isSuccessful -> return@withContext DetailReadResult.Failed
                    else -> response.body.string()
                }
            }
            val found = parse(page) ?: return@withContext DetailReadResult.Failed
            onPage(normalizeLink(link), page) // 作者样式在同一个页面里，不用再取一次
            found
        } catch (_: IOException) {
            DetailReadResult.Failed
        } catch (_: IllegalArgumentException) {
            DetailReadResult.Failed // 链接不是合法网址
        }
    }

    companion object {
        /** 整理成和正文接口一样的形状；不是文章页时为 null。 */
        fun parse(page: String): DetailReadResult.Hit? {
            val document = Jsoup.parse(page)
            document.outputSettings().prettyPrint(false) // 不增减空白，文字和原页一致
            val content = document.getElementById("page-content") ?: return null
            // 作者的 CSS 由 AuthorStyles 管，留在正文里会影响统一样式；脚本不动
            content.select("style").remove()
            val tags = document.select(".page-tags a").map { it.text().trim() }.filter { it.isNotEmpty() && !it.startsWith("_") }
            return DetailReadResult.Hit(
                content.outerHtml(), tags.joinToString(" "),
                document.getElementById("page-title")?.text()?.trim()?.ifEmpty { null }
            )
        }
    }
}
