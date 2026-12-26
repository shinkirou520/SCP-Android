package info.free.scp.data.catalog

import androidx.sqlite.db.SimpleSQLiteQuery
import info.free.scp.Startup
import info.free.scp.db.DetailDatabase
import info.free.scp.db.ScpDao
import info.free.scp.db.ScpDatabase
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** 目录、标签和正文检索的唯一入口。所有方法都在 IO 线程执行，并等待启动阶段对应的数据库就绪。 */
object CatalogRepository {
    private class Session(val dao: ScpDao, val hasPages: Boolean, val hasTags: Boolean) {
        val sql = CatalogSql(hasPages)
        fun entries(query: SqlQuery) = dao.entries(query.toSqlite())
        fun counts(query: SqlQuery) = dao.counts(query.toSqlite())
    }

    @Volatile private var cached: Session? = null

    private fun session(): Session? {
        cached?.let { return it }
        val dao = ScpDatabase.getInstance()?.scpDao() ?: return null
        val tables = dao.names(SimpleSQLiteQuery("SELECT name FROM sqlite_master WHERE type = 'table'"))
        return Session(dao, "scp_page" in tables, "scp_tag" in tables).also { cached = it }
    }

    private suspend fun <T> query(fallback: T, block: Session.() -> T): T {
        Startup.awaitCatalog()
        return withContext(Dispatchers.IO) { session()?.block() ?: fallback }
    }

    suspend fun entries(category: Category, group: String?): List<CatalogEntry> =
        query(emptyList()) { entries(sql.entries(category, group)) }

    suspend fun groups(category: Category): List<CatalogGroup> = query(emptyList()) {
        sql.groups(category)?.let(::counts).orEmpty().map { row ->
            val label = when (category.grouping) {
                Grouping.NUMBER -> numberGroupLabel(row.name.toInt())
                Grouping.DOC_TYPE -> docTypeLabel(row.name.toInt())
                else -> subTypeLabel(row.name)
            }
            CatalogGroup(row.name, label, row.count)
        }
    }

    suspend fun categoryCounts(): Map<Category, Int> = query(emptyMap()) {
        val counts = counts(sql.typeCounts()).associate { it.name.toInt() to it.count }
        Category.entries.associateWith { category -> category.types.sumOf { counts[it] ?: 0 } }
    }

    suspend fun byLink(link: String): CatalogEntry? = query(null) {
        entries(sql.byLink(link)).firstOrNull() ?: entries(sql.byLegacyLink(link)).firstOrNull()
    }

    /** 结果按传入顺序返回，目录里没有的链接被跳过。 */
    suspend fun byLinks(links: List<String>): List<CatalogEntry> = query(emptyList()) {
        val found = links.distinct().chunked(500).flatMap { entries(sql.byLinks(it)) }.associateBy { it.link }
        links.mapNotNull { found[normalizeLink(it)] }
    }

    suspend fun next(entry: CatalogEntry): CatalogEntry? = query(null) { entries(sql.next(entry)).firstOrNull() }

    suspend fun previous(entry: CatalogEntry): CatalogEntry? =
        query(null) { entries(sql.previous(entry)).firstOrNull() }

    /** 输入像编号时，对应文档排在最前面。 */
    suspend fun search(keyword: String, limit: Int = 300): List<CatalogEntry> = query(emptyList()) {
        val numbered = DocNumber.candidates(keyword).flatMap { entries(sql.byLink(it.link)) }
        (numbered + entries(sql.searchTitle(keyword.trim(), limit))).distinctBy { it.link }
    }

    suspend fun random(types: List<Int>, count: Int): List<CatalogEntry> =
        query(emptyList()) { entries(sql.random(types, count)).distinctBy { it.link }.shuffled() }

    suspend fun tags(): Map<String, Int> = query(emptyMap()) {
        if (hasTags) counts(sql.tags()).associate { it.name to it.count } else emptyMap()
    }

    suspend fun byTag(tag: String): List<CatalogEntry> =
        query(emptyList()) { if (hasTags) entries(sql.byTag(tag)) else emptyList() }

    suspend fun tagsOf(link: String): List<String> =
        query(emptyList()) { if (hasTags) counts(sql.tagsOf(link)).map { it.name } else emptyList() }

    /** 以 [base] 开头的下级链接，多数是文章的分页。 */
    suspend fun pagesOf(base: String): List<String> =
        query(emptyList()) { if (hasPages) counts(sql.pagesOf(base)).map { it.name } else emptyList() }

    /** 智能搜索用：符合条件的链接和评分。旧目录库没有标签和页面表时为空。 */
    suspend fun ratingsByTag(tag: String): Map<String, Int> = ratings { sql.ratingsByTag(tag) }
    suspend fun ratingsByTitle(word: String): Map<String, Int> = ratings { sql.ratingsByTitle(word) }
    suspend fun ratingsBySnippet(word: String): Map<String, Int> = ratings { sql.ratingsBySnippet(word) }

    private suspend fun ratings(build: Session.() -> SqlQuery): Map<String, Int> =
        query(emptyMap()) { if (hasTags && hasPages) counts(build()).associate { it.name to it.count } else emptyMap() }

    suspend fun hasDetailSearch(): Boolean {
        Startup.awaitDetail()
        return DetailDatabase.ready
    }

    /**
     * 全文搜索：把正文库按 rowid 切片并行扫描，边扫边推送累计结果和进度，见 [orderedScan]。
     * 不建全文索引，不占额外空间；为什么这样选见 docs/search-performance.md。
     */
    fun searchDetail(keyword: String): Flow<DetailSearch> = flow {
        Startup.awaitDetail()
        val word = keyword.trim()
        val dao = DetailDatabase.getInstance()?.detailDao()
        val last = dao?.maxRowId() ?: 0L
        if (dao == null || word.isEmpty()) emit(DetailSearch(emptyList(), 1f))
        else emitAll(orderedScan(
            detailSlices(last), DETAIL_RESULT_LIMIT, SEARCH_WORKERS,
            read = { dao.containing(word, it) },
            resolve = { links -> byLinks(links.map { normalizeLink(it) }.distinct()) }
        ).map { DetailSearch(it.entries, it.progress) })
    }.flowOn(Dispatchers.IO)

    /** [links] 各自的标签，一次查完；没有标签的不在结果里。 */
    suspend fun tagsOf(links: Collection<String>): Map<String, List<String>> = query(emptyMap()) {
        if (!hasTags) emptyMap()
        else links.map { normalizeLink(it) }.distinct().chunked(500).flatMap { dao.linkTags(sql.tagsOf(it).toSqlite()) }.groupBy({ it.link }, { it.tag })
    }

    /** 属于这些类型的全部链接。 */
    suspend fun linksOf(types: Set<Int>): Set<String> = query(emptySet()) { dao.names(sql.linksOf(types).toSqlite()).toHashSet() }

    private const val SEARCH_WORKERS = 4
    const val DETAIL_RESULT_LIMIT = 500
}

private fun SqlQuery.toSqlite() = SimpleSQLiteQuery(sql, args.toTypedArray())

data class DetailSearch(val entries: List<CatalogEntry>, val progress: Float) {
    val done: Boolean get() = progress >= 1f
}

/** 每片约 1500 篇；正文库的 rowid 基本连续。 */
internal fun detailSlices(lastRowId: Long, size: Long = 1500): List<LongRange> =
    (1..lastRowId step size).map { it..minOf(it + size - 1, lastRowId) }
