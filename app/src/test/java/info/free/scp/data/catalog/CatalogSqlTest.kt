package info.free.scp.data.catalog

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/** 在内置目录库的副本上执行真正的查询。 */
class CatalogSqlTest {
    private val sql = CatalogSql(hasPages = true)

    @Test
    fun everyCatalogRowIsReachableThroughExactlyOneCategory() {
        val types = rows(SqlQuery("SELECT DISTINCT scp_type AS t FROM scps")) { getInt("t") }
        val covered = Category.entries.flatMap { it.types }
        assertEquals(covered.size, covered.toSet().size)
        assertEquals(emptyList<Int>(), types - covered.toSet())
    }

    @Test
    fun groupCountsMatchTheirContentsAndAddUpToTheCategory() {
        Category.entries.forEach { category ->
            val all = entries(sql.entries(category, null)).map { it.id }
            assertTrue(category.name, all.isNotEmpty())
            val groups = sql.groups(category)?.let { rows(it) { getString("name") to getInt("count") } } ?: return@forEach
            val grouped = groups.flatMap { (key, count) ->
                entries(sql.entries(category, key)).map { it.id }.also { assertEquals("${category.name}/$key", count, it.size) }
            }
            assertEquals(category.name, all.sorted(), grouped.sorted())
        }
    }

    @Test
    fun seriesGroupsAreInNumberOrder() {
        val keys = rows(checkNotNull(sql.groups(Category.SERIES))) { getString("name").toInt() }
        assertEquals(keys.sorted(), keys)
        assertEquals(0, keys.first())
    }

    @Test
    fun nextAndPreviousFollowTheCatalogAndSkipGaps() {
        val series = entries(sql.entries(Category.SERIES, null))
        series.zipWithNext().filter { (a, b) -> a.number != b.number }.forEach { (a, b) ->
            assertEquals(b.number, entries(sql.next(a)).single().number)
            assertEquals(a.number, entries(sql.previous(b)).single().number)
        }
        assertEquals(emptyList<CatalogEntry>(), entries(sql.previous(series.first())))
        assertEquals(emptyList<CatalogEntry>(), entries(sql.next(series.last())))
    }

    @Test
    fun lookupByLinkIgnoresCaseAndCarriesPageData() {
        val entry = entries(sql.byLink("/SCP-173")).single()
        assertTrue(entry.title, entry.title.startsWith("SCP-173"))
        assertEquals("euclid", entry.objectClass)
        assertNotNull(entry.snippet)
        assertNotNull(entries(sql.byLink("/scp-cn-1000")).single().rating)
    }

    @Test
    fun titleSearchRanksExactMatchFirstAndTreatsWildcardsLiterally() {
        val first = entries(sql.searchTitle("SCP-173", 50)).first()
        assertEquals("/scp-173", first.link)
        val percent = entries(sql.searchTitle("100%", 50))
        assertTrue(percent.all { "100%" in it.title })
        assertTrue(entries(sql.searchTitle("' OR 1=1 --", 50)).isEmpty())
    }

    @Test
    fun smartSearchConditionsReturnLinksThatExist() {
        val links = { query: SqlQuery -> rows(query) { getString("name") to getInt("count") }.toMap() }
        val tagged = links(sql.ratingsByTag("逆模因"))
        assertTrue("/scp-055" in tagged)
        assertTrue("/scp-173" in links(sql.ratingsByTitle("雕像")))
        assertTrue(links(sql.ratingsBySnippet("收容")).size > 1000)
        assertTrue(links(sql.ratingsBySnippet("%")).size < 5000)
        assertEquals(tagged.size, tagged.keys.count { rows(sql.byLink(it)) { getString("link") }.isNotEmpty() })
    }

    @Test
    fun worksWithoutPageTable() {
        val entry = entries(CatalogSql(hasPages = false).byLink("/scp-173")).single()
        assertNull(entry.rating)
        assertNull(entry.objectClass)
    }

    @Test
    fun everyCreationTimeCanBeParsed() {
        val dated = Category.entries.flatMap { entries(sql.entries(it, null)) }.filter { !it.created.isNullOrBlank() }
        assertTrue(dated.size > 8000)
        assertEquals(emptyList<String?>(), dated.filter { it.createdAt == null }.map { it.created })
    }

    @Test
    fun randomStaysWithinRequestedTypes() {
        val picks = entries(sql.random(Category.TALES_CN.types, 30))
        assertEquals(30, picks.size)
        assertTrue(picks.all { it.type in Category.TALES_CN.types })
    }

    @Test
    fun tagsAndDocumentsAgree() {
        val (tag, count) = rows(sql.tags()) { getString("name") to getInt("count") }.first { it.second in 50..500 }
        val documents = entries(sql.byTag(tag))
        assertEquals(documents.size, documents.map { it.link }.toSet().size)
        assertTrue(documents.size <= count)
        assertTrue(rows(sql.tagsOf(documents.first().link)) { getString("name") }.contains(tag))
    }

    @Test
    fun findsThePagesOfAnArticle() {
        val pages = rows(sql.pagesOf("/scp-6500")) { getString("name") }
        assertTrue(pages.toString(), pages.size == 9 && "/scp-6500/offset/9" in pages)
        assertTrue(rows(sql.pagesOf("/scp-650")) { getString("name") }.isEmpty())
    }

    @Test
    fun hotQueriesUseIndexes() {
        val entry = entries(sql.byLink("/scp-173")).single()
        listOf(sql.byLink("/scp-173"), sql.next(entry), sql.previous(entry), sql.entries(Category.SERIES, "3"), sql.byTag("原创"), sql.pagesOf("/scp-6500"),
            sql.tagsOf(listOf("/scp-173", "/scp-096")), sql.linksOf(setOf(1)))
            .forEach { query ->
                val plan = rows(SqlQuery("EXPLAIN QUERY PLAN " + query.sql, *query.args.toTypedArray())) { getString("detail") }
                assertTrue(plan.joinToString(), plan.none { it.startsWith("SCAN") })
            }
    }

    @Test
    fun tagsOfManyDocumentsMatchOneByOne() {
        val links = entries(sql.byTag("原创")).take(300).map { it.link } + "/没有这一篇"
        val together = rows(sql.tagsOf(links)) { getString("link") to getString("tag") }.groupBy({ it.first }, { it.second })
        links.forEach { link -> assertEquals(link, rows(sql.tagsOf(link)) { getString("name") }, together[link].orEmpty()) }
    }

    @Test
    fun linksOfTypesCoverTheCategory() {
        val links = rows(sql.linksOf(Category.TALES_CN.types.toSet())) { getString("link") }
        assertEquals(entries(sql.entries(Category.TALES_CN, null)).map { it.link }.toSet(), links.toSet())
        assertEquals(links.size, links.toSet().size)
    }

    companion object {
        private lateinit var file: File
        private lateinit var connection: Connection

        @BeforeClass @JvmStatic
        fun open() {
            file = File.createTempFile("catalog", ".db")
            File("src/main/assets/scp_category_v2.db").copyTo(file, overwrite = true)
            connection = DriverManager.getConnection("jdbc:sqlite:$file")
            connection.createStatement().use { statement ->
                (CatalogSql.INDEXES + CatalogSql.TAG_INDEX).forEach(statement::executeUpdate)
            }
        }

        @AfterClass @JvmStatic
        fun close() {
            connection.close()
            file.delete()
        }

        private fun <T> rows(query: SqlQuery, read: ResultSet.() -> T): List<T> =
            connection.prepareStatement(query.sql).use { statement ->
                query.args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                statement.executeQuery().use { result -> buildList { while (result.next()) add(result.read()) } }
            }

        private fun entries(query: SqlQuery) = rows(query) {
            CatalogEntry(getInt("id"), getInt("number"), getString("title"), getString("link"), getInt("type"), getString("sub"),
                getString("author"), getString("created"), getObject("rating") as Int?, getString("objectClass"), getString("snippet"))
        }
    }
}
