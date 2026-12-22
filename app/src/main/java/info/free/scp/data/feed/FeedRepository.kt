package info.free.scp.data.feed

import info.free.scp.bean.FeedIndexModel
import info.free.scp.bean.FeedModel
import info.free.scp.service.HttpManager
import kotlinx.coroutines.CancellationException

enum class FeedKind(internal val path: String, val title: String, val ranked: Boolean, val paged: Boolean = true) {
    LATEST_CREATED("latest_cn", "最近原创", false),
    LATEST_TRANSLATED("latest_translated", "最近翻译", false),
    TOP_ALL("top_rated_all", "全部最高分", true),
    TOP_SCP("top_rated_scp", "原创 SCP", true),
    TOP_TALES("top_rated_tale", "原创故事", true),
    TOP_GOI("top_rated_goi", "GOI 格式", true, paged = false),
    TOP_WANDERERS("top_rated_wanderers", "图书馆", true)
}

/** 联网列表。失败交给界面在原位置显示并提供重试。 */
object FeedRepository {
    suspend fun index(): Result<FeedIndexModel> = request { HttpManager.api.getLatestIndex() }

    suspend fun page(kind: FeedKind, page: Int): Result<List<FeedModel>> = request {
        val response = if (kind == FeedKind.TOP_GOI) HttpManager.api.getTopRatedGoi()
        else HttpManager.api.getFeed(kind.path, page)
        // Gson 不校验非空声明，缺字段时可能是 null
        @Suppress("USELESS_CAST")
        (response.results as List<FeedModel>?).orEmpty()
    }

    private suspend fun <T> request(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }
}

/** 从 rank 文本里取出的作者、评分和评论数。 */
data class FeedMeta(val author: String?, val rating: Int?, val comments: Int?)

private val feedMetaLine = Regex("^(发布者|作者|评分|评论数)[：:]\\s*(.*)$")

fun FeedModel.meta(): FeedMeta {
    val fields = rank.orEmpty().lines().mapNotNull { feedMetaLine.find(it.trim()) }
        .associate { it.groupValues[1] to it.groupValues[2].trim() }
    return FeedMeta(
        author = (fields["发布者"] ?: fields["作者"])?.takeIf { it.isNotEmpty() },
        rating = (fields["评分"] ?: rank.orEmpty().takeIf { fields.isEmpty() })?.trim()?.removePrefix("+")?.toIntOrNull(),
        comments = (fields["评论数"] ?: commentCount)?.toIntOrNull()
    )
}
