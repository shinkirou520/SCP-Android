package info.free.scp.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy.Companion.REPLACE
import androidx.room.Query
import androidx.room.Transaction
import info.free.scp.bean.ScpLikeBox
import info.free.scp.bean.ScpLikeModel
import kotlinx.coroutines.flow.Flow

data class BoxCount(val boxId: Int, val count: Int)

/** 收藏、已读标记和收藏夹。 */
@Dao
interface LikeAndReadDao {
    @Insert(onConflict = REPLACE)
    fun save(info: ScpLikeModel)

    @Query("SELECT * FROM like_table WHERE link = :link LIMIT 1")
    fun getInfoByLink(link: String): ScpLikeModel?

    @Query("SELECT * FROM like_table WHERE link = :link LIMIT 1")
    fun observe(link: String): Flow<ScpLikeModel?>

    /** 旧数据里 boxId 可能是 0 或指向已删除的收藏夹，这些收藏归入默认收藏夹显示。 */
    @Query("SELECT * FROM like_table WHERE `like` = 1 AND (boxId = :boxId OR " +
        "(:boxId = 1 AND boxId NOT IN (SELECT id FROM like_box_table))) ORDER BY title")
    fun observeBox(boxId: Int): Flow<List<ScpLikeModel>>

    @Query("SELECT CASE WHEN boxId IN (SELECT id FROM like_box_table) THEN boxId ELSE 1 END AS boxId, " +
        "count(*) AS count FROM like_table WHERE `like` = 1 GROUP BY 1")
    fun observeBoxCounts(): Flow<List<BoxCount>>

    @Query("SELECT link FROM like_table WHERE hasRead = 1")
    fun observeReadLinks(): Flow<List<String>>

    @Query("SELECT link FROM like_table WHERE `like` = 1")
    fun observeLikedLinks(): Flow<List<String>>

    @Query("SELECT * FROM like_box_table ORDER BY id")
    fun getLikeBox(): List<ScpLikeBox>

    @Query("SELECT * FROM like_box_table ORDER BY id")
    fun observeBoxes(): Flow<List<ScpLikeBox>>

    @Query("SELECT * FROM like_box_table WHERE id = :boxId")
    fun getLikeBoxById(boxId: Int): ScpLikeBox?

    @Insert(onConflict = REPLACE)
    fun saveLikeBox(box: ScpLikeBox)

    @Query("DELETE FROM like_box_table WHERE id = :boxId")
    fun deleteLikeBoxById(boxId: Int)

    /** 取消收藏过的条目留着原来的 boxId，不用动它们。 */
    @Query("UPDATE like_table SET boxId = :moveTo, `like` = :keepLiked WHERE `like` = 1 AND boxId = :boxId")
    fun emptyBox(boxId: Int, moveTo: Int, keepLiked: Boolean): Int

    @Transaction
    fun deleteBox(boxId: Int, moveTo: Int, keepLiked: Boolean) {
        emptyBox(boxId, moveTo, keepLiked)
        deleteLikeBoxById(boxId)
    }
}
