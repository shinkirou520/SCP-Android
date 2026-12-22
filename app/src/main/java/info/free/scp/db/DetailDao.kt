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

    /** instr 比 LIKE 快，也不需要转义通配符。中文没有大小写；英文关键词区分大小写，所以两边都转小写。 */
    @Query("SELECT link FROM scp_detail WHERE rowid BETWEEN :from AND :to AND instr(lower(detail), lower(:keyword)) > 0")
    fun linksContaining(keyword: String, from: Long, to: Long): List<String>

    /** 只读行头判断有没有正文，不把整篇 HTML 读出来。 */
    @Query("SELECT link FROM scp_detail WHERE link IN (:links) AND typeof(detail) = 'text'")
    fun linksWithBody(links: List<String>): List<String>
}
