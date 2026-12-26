package info.free.scp.data.catalog

import info.free.scp.util.normalizeLink

internal class SqlQuery(val sql: String, vararg args: Any) {
    val args: List<Any> = args.toList()
}

/**
 * 目录库查询。scp_page / scp_tag 不在 Room 实体里（旧目录库没有这两张表），所以 SQL 在这里拼，
 * 用户输入一律走绑定参数；JVM 测试直接在内置目录库上执行这些语句。
 */
internal class CatalogSql(private val hasPages: Boolean) {
    private fun select(snippet: Boolean = false): String {
        val base = "SELECT s._id AS id, s._index AS number, s.title AS title, s.link AS link, s.scp_type AS type, " +
            "s.sub_scp_type AS sub, s.author AS author, s.created_time AS created"
        if (!hasPages) return "$base, NULL AS rating, NULL AS objectClass, NULL AS snippet FROM scps s"
        val text = if (snippet) "p.snippet" else "NULL"
        return "$base, p.rating AS rating, p.object_class AS objectClass, $text AS snippet " +
            "FROM scps s LEFT JOIN scp_page p ON p.link = s.link"
    }

    private fun types(category: Category) = category.types.joinToString(",")

    fun entries(category: Category, group: String?): SqlQuery {
        val where = "WHERE s.scp_type IN (${types(category)})"
        val order = "ORDER BY s.scp_type, s._index"
        if (group == null) return SqlQuery("${select()} $where $order")
        return when (category.grouping) {
            Grouping.NUMBER -> {
                val block = group.toInt()
                val end = if (block >= MAX_SERIES_BLOCK) Int.MAX_VALUE else block * 1000 + 999
                SqlQuery("${select()} $where AND s._index BETWEEN ? AND ? $order", block * 1000, end)
            }
            Grouping.SUB_TYPE -> SqlQuery("${select()} $where AND s.sub_scp_type = ? $order", group)
            Grouping.REGION ->
                SqlQuery("${select()} $where AND substr(s.sub_scp_type, 1, ?) = ? $order", group.length + 1, "$group-")
            Grouping.DOC_TYPE -> SqlQuery("${select()} WHERE s.scp_type = ? $order", group.toInt())
            Grouping.NONE -> SqlQuery("${select()} $where $order")
        }
    }

    /** 返回 (name, count)，顺序即显示顺序。 */
    fun groups(category: Category): SqlQuery? {
        val key = when (category.grouping) {
            Grouping.NUMBER -> "min(_index / 1000, $MAX_SERIES_BLOCK)"
            Grouping.SUB_TYPE -> "sub_scp_type"
            Grouping.REGION -> "substr(sub_scp_type, 1, instr(sub_scp_type, '-') - 1)"
            Grouping.DOC_TYPE -> "scp_type"
            Grouping.NONE -> return null
        }
        return SqlQuery("SELECT $key AS name, count(*) AS count FROM scps WHERE scp_type IN (${types(category)}) " +
            "GROUP BY 1 ORDER BY min(scp_type), min(_index)")
    }

    fun typeCounts() = SqlQuery("SELECT scp_type AS name, count(*) AS count FROM scps GROUP BY scp_type")

    fun byLink(link: String) =
        SqlQuery("${select(snippet = true)} WHERE s.link = ? ORDER BY s._id LIMIT 1", normalizeLink(link))

    /** Spider 规范化链接之前的目录库：忽略大小写并去掉锚点再比。会扫全表，只在精确查询落空时用。 */
    fun byLegacyLink(link: String) = SqlQuery(
        "${select(snippet = true)} WHERE (CASE WHEN instr(s.link, '#') > 0 " +
            "THEN substr(s.link, 1, instr(s.link, '#') - 1) ELSE s.link END) = ? COLLATE NOCASE ORDER BY s._id LIMIT 1",
        normalizeLink(link)
    )

    fun byLinks(links: List<String>) = SqlQuery(
        "${select(snippet = true)} WHERE s.link IN (${links.joinToString(",") { "?" }}) ORDER BY s._id DESC",
        *links.map { normalizeLink(it) }.toTypedArray()
    )

    // 编号可能有空缺（2614 → 2616、9998 → 100000），按顺序取最近的一篇而不是 ±1
    fun next(entry: CatalogEntry) = SqlQuery(
        "${select()} WHERE s.scp_type = ? AND s._index > ? ORDER BY s._index LIMIT 1", entry.type, entry.number)

    fun previous(entry: CatalogEntry) = SqlQuery(
        "${select()} WHERE s.scp_type = ? AND s._index < ? ORDER BY s._index DESC LIMIT 1", entry.type, entry.number)

    /** 完全一致 > 开头一致 > 包含。 */
    fun searchTitle(keyword: String, limit: Int) = SqlQuery(
        "${select(snippet = true)} WHERE s.title LIKE ? ESCAPE '\\' ORDER BY " +
            "CASE WHEN s.title = ? THEN 0 WHEN s.title LIKE ? ESCAPE '\\' THEN 1 ELSE 2 END, s.scp_type, s._index LIMIT ?",
        "%${escapeLike(keyword)}%", keyword, "${escapeLike(keyword)}%", limit
    )

    fun random(types: List<Int>, count: Int): SqlQuery {
        val filter = if (types.isEmpty()) "scp_type <> 100" else "scp_type IN (${types.joinToString(",")})"
        return SqlQuery("${select(snippet = true)} WHERE s._id IN " +
            "(SELECT _id FROM scps WHERE $filter ORDER BY random() LIMIT ?)", count)
    }

    fun tags() = SqlQuery("SELECT tag AS name, count(*) AS count FROM scp_tag GROUP BY tag ORDER BY count DESC, tag")

    fun byTag(tag: String) = SqlQuery(
        "${select()} WHERE s.link IN (SELECT link FROM scp_tag WHERE tag = ?) GROUP BY s.link " +
            "ORDER BY s.scp_type, s._index", tag)

    fun tagsOf(link: String) =
        SqlQuery("SELECT tag AS name, 0 AS count FROM scp_tag WHERE link = ? ORDER BY tag", normalizeLink(link))

    /** 一次查多篇，返回 (link, tag)。 */
    fun tagsOf(links: List<String>) =
        SqlQuery("SELECT link, tag FROM scp_tag WHERE link IN (${links.joinToString(",") { "?" }}) ORDER BY link, tag", *links.toTypedArray())

    fun linksOf(types: Set<Int>) = SqlQuery("SELECT DISTINCT link FROM scps WHERE scp_type IN (${types.joinToString(",")})")

    /** 目录里记录的分页。'0' 是 '/' 的下一个字符，用范围查询才走得到主键索引。 */
    fun pagesOf(base: String) = SqlQuery("SELECT link AS name, 0 AS count FROM scp_page WHERE link > ? AND link < ?", "$base/", "${base}0")

    /** 智能搜索的三种条件，返回 (链接, 评分)。 */
    fun ratingsByTag(tag: String) = SqlQuery(
        "SELECT t.link AS name, coalesce(p.rating, 0) AS count FROM scp_tag t LEFT JOIN scp_page p ON p.link = t.link WHERE t.tag = ?", tag)

    fun ratingsByTitle(word: String) = SqlQuery(
        "SELECT s.link AS name, coalesce(p.rating, 0) AS count FROM scps s LEFT JOIN scp_page p ON p.link = s.link " +
            "WHERE s.title LIKE ? ESCAPE '\\'", "%${escapeLike(word)}%")

    fun ratingsBySnippet(word: String) = SqlQuery(
        "SELECT link AS name, coalesce(rating, 0) AS count FROM scp_page WHERE snippet LIKE ? ESCAPE '\\'", "%${escapeLike(word)}%")

    companion object {
        /** 目录库由 Spider 导出、不带索引；打开时补上。不属于 Room 实体，不影响 schema 校验。 */
        val INDEXES = listOf(
            "CREATE INDEX IF NOT EXISTS idx_scps_link ON scps(link)",
            "CREATE INDEX IF NOT EXISTS idx_scps_type_number ON scps(scp_type, _index)"
        )
        const val TAG_INDEX = "CREATE INDEX IF NOT EXISTS idx_scp_tag_tag ON scp_tag(tag, link)"

        fun escapeLike(text: String) = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    }
}
