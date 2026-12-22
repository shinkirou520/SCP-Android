package info.free.scp.data.detail

import info.free.scp.Startup
import info.free.scp.db.DetailDatabase
import info.free.scp.service.HttpManager
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException

/** 正文：本地库优先，没有时联网。 */
internal object DetailRepository {
    suspend fun load(link: String): DetailReadResult = when (val local = loadOffline(link)) {
        is DetailReadResult.Hit -> local
        else -> when (val online = loadOnline(link)) {
            // 联网失败时，本地库明确记录的“不存在”更有用
            DetailReadResult.Failed -> if (local == DetailReadResult.NotFound) local else online
            else -> online
        }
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

    suspend fun loadOnline(link: String): DetailReadResult = withContext(Dispatchers.IO) {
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
