package info.free.scp.db

import androidx.room.Dao
import androidx.room.Query
import info.free.scp.bean.ScpDetail

@Dao
interface DetailDao {
    @Query("SELECT * FROM scp_detail WHERE link = :link")
    fun getArticle(link: String): ScpDetail?

    @Query(LEGACY_DETAIL_LOOKUP)
    fun getLegacyArticle(link: String): ScpDetail?

    @Query("SELECT coalesce(max(rowid), 0) FROM scp_detail")
    fun maxRowId(): Long

    /** 一段 rowid 里包含 [keyword] 的文章，按 rowid 排列。instr 比 LIKE 快，也不需要转义通配符。 */
    fun containing(keyword: String, rows: LongRange): List<String> =
        if (hasCase(keyword)) linksContainingAnyCase(keyword, rows.first, rows.last) else linksContaining(keyword, rows.first, rows.last)

    @Query("SELECT link FROM scp_detail WHERE rowid BETWEEN :from AND :to AND instr(detail, :keyword) > 0 ORDER BY rowid")
    fun linksContaining(keyword: String, from: Long, to: Long): List<String>

    /** 系统的 lower() 经过 ICU，要把整篇正文转一遍，只在关键词有大小写之分时用。 */
    @Query("SELECT link FROM scp_detail WHERE rowid BETWEEN :from AND :to AND instr(lower(detail), lower(:keyword)) > 0 ORDER BY rowid")
    fun linksContainingAnyCase(keyword: String, from: Long, to: Long): List<String>

    /** 只读行头判断有没有正文，不把整篇 HTML 读出来。 */
    @Query("SELECT link FROM scp_detail WHERE link IN (:links) AND typeof(detail) = 'text'")
    fun linksWithBody(links: List<String>): List<String>
}

/** 中文、数字和标点没有大小写，两种查法结果相同。 */
internal fun hasCase(text: String): Boolean = text.any { it.lowercaseChar() != it || it.uppercaseChar() != it }
