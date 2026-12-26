package info.free.scp.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy.Companion.REPLACE
import androidx.room.Query
import info.free.scp.bean.ScpRecordModel
import kotlinx.coroutines.flow.Flow

/** 阅读历史（viewListType = 0）和待读（viewListType = 1），一篇文档只在其中一个列表里。 */
@Dao
interface ReadRecordDao {
    @Insert(onConflict = REPLACE)
    fun save(info: ScpRecordModel)

    /** 整批在一个事务里，界面也只刷新一次。 */
    @Insert(onConflict = REPLACE)
    fun saveAll(info: List<ScpRecordModel>)

    @Query("SELECT * FROM records WHERE link = :link LIMIT 1")
    fun getInfoByLink(link: String): ScpRecordModel?

    @Query("SELECT * FROM records WHERE viewListType = :viewType ORDER BY viewTime DESC")
    fun observe(viewType: Int): Flow<List<ScpRecordModel>>

    @Query("SELECT * FROM records WHERE viewListType = 0 ORDER BY viewTime DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ScpRecordModel>>

    @Query("SELECT link FROM records WHERE viewListType = 1")
    fun observeLaterLinks(): Flow<List<String>>

    @Query("DELETE FROM records WHERE link = :link AND viewListType = :viewType")
    fun delete(link: String, viewType: Int)

    @Query("DELETE FROM records WHERE viewListType = 0")
    fun clearHistory()
}
