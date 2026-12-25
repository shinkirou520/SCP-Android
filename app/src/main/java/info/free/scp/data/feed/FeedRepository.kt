package info.free.scp.data.feed

import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.bean.FeedModel
import info.free.scp.service.HttpManager
import info.free.scp.service.await
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.IOException

/** [path] 是中文站上对应的列表页，翻页时在后面加 `/[pageKey]/页码`。 */
enum class FeedKind(private val path: String, private val pageKey: String, val title: String, val ranked: Boolean) {
    LATEST_CREATED("most-recently-created-cn", "p", "最近原创", false),
    LATEST_TRANSLATED("most-recently-created-translated", "p", "最近翻译", false),
    TOP_ALL("top-rated-pages", "all_p", "全部最高分", true),
    TOP_SCP("top-rated-pages/pagescp_limit/1/all_range/-/scp_range/others", "scp_p", "原创 SCP", true),
    TOP_TALES("top-rated-pages/pagetale_limit/1/all_range/-/tale_range/others", "tale_p", "原创故事", true),
    TOP_GOI("top-rated-pages/pagegoiformat_limit/1/all_range/-/goiformat_range/others", "goiformat_p", "GOI 格式", true),
    TOP_WANDERERS("top-rated-pages/pagewanderers_limit/1/all_range/-/wanderers_range/others", "wanderers_p", "图书馆", true);

    internal fun pathOf(page: Int) = if (page > 1) "$path/$pageKey/$page" else path
}

/** 联网列表，直接解析中文站的列表页。失败交给界面在原位置显示并提供重试。 */
internal object FeedRepository {
    /** 页码超过最后一页时，中文站返回最后一页。 */
    suspend fun page(
        kind: FeedKind, page: Int,
        client: OkHttpClient = HttpManager.client, site: String = SCP_SITE_URL
    ): Result<List<FeedModel>> = try {
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url("$site/${kind.pathOf(page)}").build()
            val html = client.newCall(request).await().use { response ->
                if (!response.isSuccessful) throw IOException("服务器返回 ${response.code}")
                response.body.string()
            }
            Result.success(FeedParser.rows(html) ?: throw IOException("不是列表页"))
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }
}

internal object FeedParser {
    private val labeled = Regex("^(发布者|评分|评论数)[：:]\\s*(.*)$")

    /** 页面里没有列表时为 null，和“列表是空的”区分开。 */
    fun rows(html: String): List<FeedModel>? {
        val content = Jsoup.parse(html).getElementById("page-content") ?: return null
        if (content.selectFirst("table") == null) return null
        return content.select("tr").mapNotNull(::row)
    }

    /** 最近列表是“页面、日期、评价或评论数”，榜单是“页面、评分、评论数”。 */
    private fun row(row: Element): FeedModel? {
        val cells = row.select("> td")
        val page = cells.firstOrNull()?.selectFirst("a[href^=/]") ?: return null
        val link = normalizeLink(page.attr("href"))
        val title = page.text().trim().ifEmpty { link.trimStart('/') }
        val second = cells.getOrNull(1)
        val third = cells.getOrNull(2)
        val date = second?.selectFirst(".odate")?.text()
            ?: return FeedModel(title, link, rating = number(second?.text()), comments = number(third?.text()))
        val fields = third?.select("p").orEmpty().mapNotNull { labeled.find(it.text().trim()) }
            .associate { it.groupValues[1] to it.groupValues[2].trim() }
        return FeedModel(
            title, link, date, fields["发布者"]?.ifEmpty { null }, number(fields["评分"]),
            number(if (fields.isEmpty()) third?.text() else fields["评论数"])
        )
    }

    private fun number(text: String?): Int? = text?.trim()?.removePrefix("+")?.toIntOrNull()
}
