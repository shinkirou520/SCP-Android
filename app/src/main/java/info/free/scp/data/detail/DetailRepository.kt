package info.free.scp.data.detail

import info.free.scp.Startup
import info.free.scp.db.DetailDatabase
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/** 正文：本地库优先，没有时取中文站的页面。 */
internal object DetailRepository {
    private val site by lazy { SitePage() }
    private val changes = AtomicInteger()

    /** 本地正文每变一次加一，缓存据此作废。 */
    val revision: Int get() = changes.get()

    /** 本地正文库装入、更新或删除了内容。 */
    fun contentChanged() {
        changes.incrementAndGet()
    }

    suspend fun load(link: String): DetailReadResult =
        loadOffline(link).takeIf { it is DetailReadResult.Hit } ?: loadOnline(link)

    suspend fun loadOnline(link: String): DetailReadResult = site.load(link)

    /** 目录库和本地正文都没有标签时的补充。 */
    suspend fun loadOnlineTags(link: String): List<String> = parseTags((site.load(link) as? DetailReadResult.Hit)?.tags)

    suspend fun loadOffline(link: String): DetailReadResult {
        Startup.awaitDetail()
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
}

internal fun parseTags(raw: String?): List<String> =
    raw.orEmpty().split(',', '，', ' ').map { it.trim() }.filter { it.isNotEmpty() && it != "null" }.distinct()
