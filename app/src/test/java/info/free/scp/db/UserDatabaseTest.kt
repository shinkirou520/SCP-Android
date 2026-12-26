package info.free.scp.db

import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import info.free.scp.SCPConstants.HISTORY_TYPE
import info.free.scp.SCPConstants.LATER_TYPE
import info.free.scp.bean.ScpDetail
import info.free.scp.bean.ScpLikeBox
import info.free.scp.bean.ScpLikeModel
import info.free.scp.bean.ScpRecordModel
import info.free.scp.data.reading.ReadingListRepository
import info.free.scp.data.reading.RoomReadingListDataSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 在真正的 Room 数据库上检查批量写入和全文查询。 */
@RunWith(RobolectricTestRunner::class)
class UserDatabaseTest {
    private val database = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppInfoDatabase::class.java).allowMainThreadQueries().build()
    private val likes = database.likeAndReadDao()
    private val records = database.readRecordDao()
    private val repository = ReadingListRepository(RoomReadingListDataSource { database })

    @After fun close() = database.close()

    private fun fillBox() {
        likes.saveLikeBox(ScpLikeBox(1, "默认收藏夹"))
        likes.saveLikeBox(ScpLikeBox(2, "要删的"))
        likes.save(ScpLikeModel("/a", "甲", like = true, hasRead = true, boxId = 2))
        likes.save(ScpLikeModel("/b", "乙", like = false, hasRead = true, boxId = 2)) // 以前收藏过，已经取消
        likes.save(ScpLikeModel("/c", "丙", like = true, hasRead = false, boxId = 1))
    }

    @Test fun deletingABoxCanKeepItsDocuments() {
        fillBox()
        repository.deleteLikeBoxAndMoveToDefault(2)
        assertEquals(listOf(1), likes.getLikeBox().map { it.id })
        assertEquals(ScpLikeModel("/a", "甲", like = true, hasRead = true, boxId = 1), likes.getInfoByLink("/a"))
        assertEquals(false, likes.getInfoByLink("/b")?.like)
        assertEquals(ScpLikeModel("/c", "丙", like = true, hasRead = false, boxId = 1), likes.getInfoByLink("/c"))
    }

    @Test fun deletingABoxCanUnlikeItsDocuments() {
        fillBox()
        repository.deleteLikeBoxAndClear(2)
        assertEquals(ScpLikeModel("/a", "甲", like = false, hasRead = true, boxId = 0), likes.getInfoByLink("/a"))
        assertEquals(true, likes.getInfoByLink("/c")?.like)
        repository.deleteLikeBoxAndClear(1)
        assertEquals("默认收藏夹删不掉", listOf(1), likes.getLikeBox().map { it.id })
    }

    @Test fun aFailedBoxDeletionChangesNothing() {
        fillBox()
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER broken BEFORE DELETE ON like_box_table BEGIN SELECT RAISE(ABORT, '写入失败'); END")
        assertThrows(SQLiteException::class.java) { repository.deleteLikeBoxAndClear(2) }
        assertEquals("移出收藏夹的那一步也要撤销", ScpLikeModel("/a", "甲", like = true, hasRead = true, boxId = 2), likes.getInfoByLink("/a"))
        assertEquals(2, likes.getLikeBox().size)
    }

    @Test fun aFailedBatchAddsNothing() {
        records.save(ScpRecordModel("/a", "甲", HISTORY_TYPE))
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER broken BEFORE INSERT ON records WHEN new.link = '/bad' BEGIN SELECT RAISE(ABORT, '写入失败'); END")
        assertThrows(SQLiteException::class.java) { repository.addAllToLater(listOf("/a" to "甲", "/b" to "乙", "/bad" to "坏")) }
        assertEquals(HISTORY_TYPE, records.getInfoByLink("/a")?.viewListType)
        assertEquals(null, records.getInfoByLink("/b"))
        repository.addAllToLater(listOf("/A" to "甲", "/b" to "乙"))
        assertEquals("链接照样规范化", LATER_TYPE, records.getInfoByLink("/a")?.viewListType)
        assertEquals(LATER_TYPE, records.getInfoByLink("/b")?.viewListType)
    }

    /** 按链接查的都走主键。整张列表的查询本来就要读出大部分行，不为它们加索引。 */
    @Test fun lookupsByLinkUseThePrimaryKey() {
        listOf(
            "SELECT * FROM like_table WHERE link = '/a' LIMIT 1", "SELECT * FROM records WHERE link = '/a' LIMIT 1",
            "DELETE FROM records WHERE link = '/a' AND viewListType = 1", "SELECT * FROM like_box_table WHERE id = 1"
        ).forEach { sql ->
            database.openHelper.writableDatabase.query("EXPLAIN QUERY PLAN $sql").use { rows ->
                assertTrue(rows.moveToFirst())
                val plan = rows.getString(rows.getColumnIndexOrThrow("detail"))
                assertTrue("$sql：$plan", plan.startsWith("SEARCH"))
            }
        }
    }

    @Test fun bothWaysOfScanningFindTheSameArticles() {
        val details = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), DetailDatabase::class.java).allowMainThreadQueries().build()
        try {
            listOf("看过就会忘掉的怪物", "Dr. Bright 说：100%", "空", "忘掉怪物，BRIGHT").forEachIndexed { index, text ->
                details.openHelper.writableDatabase.execSQL("INSERT INTO scp_detail (link, detail, not_found, tags) VALUES (?, ?, 0, '')", arrayOf("/$index", text))
            }
            val dao = details.detailDao()
            for (word in listOf("怪物", "忘掉的", "100%", "：", "没有")) {
                assertEquals(false, hasCase(word))
                assertEquals(word, dao.linksContainingAnyCase(word, 1, 9), dao.containing(word, 1L..9L))
            }
            assertEquals(listOf("/1", "/3"), dao.containing("bright", 1L..9L))
            assertEquals(listOf("/3"), dao.containing("怪物", 2L..9L))
            assertTrue(hasCase("ｂ") && hasCase("É") && !hasCase("机密２"))
        } finally {
            details.close()
        }
    }
}
