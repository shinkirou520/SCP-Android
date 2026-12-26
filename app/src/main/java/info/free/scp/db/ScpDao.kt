package info.free.scp.db

import androidx.room.Dao
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import info.free.scp.data.catalog.CatalogEntry

data class NamedCount(val name: String, val count: Int)

data class LinkTag(val link: String, val tag: String)

/** 目录库只读。语句见 data/catalog/CatalogSql.kt。 */
@Dao
interface ScpDao {
    @RawQuery
    fun entries(query: SupportSQLiteQuery): List<CatalogEntry>

    @RawQuery
    fun counts(query: SupportSQLiteQuery): List<NamedCount>

    @RawQuery
    fun names(query: SupportSQLiteQuery): List<String>

    @RawQuery
    fun linkTags(query: SupportSQLiteQuery): List<LinkTag>
}
