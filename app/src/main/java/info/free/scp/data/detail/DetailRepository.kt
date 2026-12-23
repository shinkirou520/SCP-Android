package info.free.scp.data.detail

import info.free.scp.Startup
import info.free.scp.db.DetailDatabase
import info.free.scp.service.HttpManager
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException

/** 正文：本地库优先，再问正文接口，最后直接取中文站的页面。 */
internal object DetailRepository {
    private val site by lazy { SitePage() }

    suspend fun load(link: String): DetailReadResult =
        loadOffline(link).takeIf { it is DetailReadResult.Hit } ?: loadOnline(link)

    /** 结果只会是 Hit、NotFound（中文站说没有）或 Failed。 */
    suspend fun loadOnline(link: String): DetailReadResult = online(link, ::loadFromApi, site::load)

    /** 接口没有某篇不代表中文站没有，所以除了取到正文以外都要再问中文站。 */
    internal suspend fun online(
        link: String,
        api: suspend (String) -> DetailReadResult,
        site: suspend (String) -> DetailReadResult
    ): DetailReadResult {
        // 接口不支持带斜杠的链接，不必多问一次
        val known = if ('/' in DetailLinkResolver.toApiPath(link)) DetailReadResult.Missing else api(link)
        return if (known is DetailReadResult.Hit) known else site(link)
    }

    suspend fun loadOffline(link: String): DetailReadResult {
        Startup.await()
        return withContext(Dispatchers.IO) {
            try {
                val dao = DetailDatabase.getInstance()?.detailDao() ?: return@withContext DetailReadResult.Missing
                val key = normalizeLink(link)
                // 新发布的分块用规范链接，优先于旧库里的别名
                classifyDetail(dao.getArticle(key) ?: dao.getLegacyArticle(key))
            } catch (failure: Exception) {
                classifyDetail(null, failure)
            }
        }
    }

    private suspend fun loadFromApi(link: String): DetailReadResult = withContext(Dispatchers.IO) {
        val path = DetailLinkResolver.toApiPath(link)
        try {
            val response = HttpManager.api.getDetail(path)
            val html = (response.results as List<String?>?)?.firstOrNull()
            when {
                response.code == 404 -> DetailReadResult.NotFound
                !response.error.isNullOrEmpty() -> DetailReadResult.Failed
                html.isNullOrBlank() || html.trim() == "null" -> DetailReadResult.Missing
                else -> DetailReadResult.Hit(html, null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: HttpException) {
            if (failure.code() == 404) DetailReadResult.NotFound else DetailReadResult.Failed
        } catch (_: Exception) {
            DetailReadResult.Failed
        }
    }

    /** 目录库没有标签时的补充。 */
    suspend fun loadOnlineTags(link: String): List<String> = withContext(Dispatchers.IO) {
        try {
            parseTags(HttpManager.api.getTag(DetailLinkResolver.toApiPath(link)).results.firstOrNull())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
}

internal fun parseTags(raw: String?): List<String> =
    raw.orEmpty().split(',', '，', ' ').map { it.trim() }.filter { it.isNotEmpty() && it != "null" }.distinct()
