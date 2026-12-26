package info.free.scp.data.reading

import info.free.scp.SCPConstants.HISTORY_TYPE
import info.free.scp.SCPConstants.LATER_TYPE
import info.free.scp.bean.ScpLikeModel
import info.free.scp.bean.ScpLikeBox
import info.free.scp.bean.ScpRecordModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingListRepositoryTest {
    @Test
    fun setReadCreatesMissingRowAndKeepsLikeAndBoxOfExistingOne() {
        val source = FakeReadingListDataSource().apply {
            likeInfo["/scp-003"] = ScpLikeModel("/scp-003", "SCP-003", like = true, hasRead = true, boxId = 9)
        }
        val repository = ReadingListRepository(source)

        repository.setRead("/scp-002", "SCP-002", true)
        repository.setRead("/scp-003", "SCP-003", false)

        assertEquals(ScpLikeModel("/scp-002", "SCP-002", like = false, hasRead = true, boxId = 0), source.likeInfo["/scp-002"])
        assertEquals(ScpLikeModel("/scp-003", "SCP-003", like = true, hasRead = false, boxId = 9), source.likeInfo["/scp-003"])
    }

    @Test
    fun removeFromLaterLeavesHistoryAlone() {
        val source = FakeReadingListDataSource().apply {
            records["/scp-004"] = ScpRecordModel("/scp-004", "SCP-004", LATER_TYPE)
            records["/scp-005"] = ScpRecordModel("/scp-005", "SCP-005", HISTORY_TYPE)
        }
        val repository = ReadingListRepository(source)

        repository.removeFromLater("/scp-004")
        repository.removeFromLater("/scp-005")

        assertEquals(setOf("/scp-005"), source.records.keys)
    }

    @Test
    fun recordOpenedKeepsKnownTitleWhenOpenedFromABareLink() {
        val source = FakeReadingListDataSource().apply {
            records["/scp-006"] = ScpRecordModel("/scp-006", "SCP-006 不老泉", HISTORY_TYPE)
        }

        ReadingListRepository(source).recordOpened("/scp-006", "")

        assertEquals("SCP-006 不老泉", source.records["/scp-006"]?.title)
    }

    @Test
    fun defaultBoxIsCreatedOnceAndCannotBeDeleted() {
        val source = FakeReadingListDataSource()
        val repository = ReadingListRepository(source)

        repository.ensureDefaultBox()
        repository.ensureDefaultBox()
        repository.deleteLikeBoxAndClear(ReadingListRepository.DEFAULT_BOX_ID)

        assertEquals(listOf(ScpLikeBox(1, "默认收藏夹")), source.savedLikeBoxes)
    }

    @Test
    fun addToLaterConvertsExistingRecordToLater() {
        val source = FakeReadingListDataSource().apply {
            records["/scp-004"] = ScpRecordModel("/scp-004", "SCP-004", HISTORY_TYPE)
        }
        val repository = ReadingListRepository(source)

        repository.addToLater("/scp-004", "SCP-004")

        assertEquals(LATER_TYPE, source.records["/scp-004"]?.viewListType)
    }

    @Test
    fun deleteLikeBoxAndClearUnlikesDocumentsBeforeDeletingBox() {
        val likes = listOf(
            ScpLikeModel("/scp-007", "SCP-007", like = true, hasRead = false, boxId = 2),
            ScpLikeModel("/scp-008", "SCP-008", like = true, hasRead = true, boxId = 2)
        )
        val source = FakeReadingListDataSource().apply {
            likesByBoxId[2] = likes
        }
        val repository = ReadingListRepository(source)

        repository.deleteLikeBoxAndClear(2)

        assertEquals(listOf(0, 0), source.savedLikeInfoBatches.single().map { it.boxId })
        assertTrue(source.savedLikeInfoBatches.single().none { it.like })
        assertEquals(listOf(2), source.deletedLikeBoxIds)
    }

    @Test
    fun deleteLikeBoxAndMovePreservesLikesInDefaultBox() {
        val likes = listOf(
            ScpLikeModel("/scp-009", "SCP-009", like = true, hasRead = false, boxId = 3)
        )
        val source = FakeReadingListDataSource().apply {
            likesByBoxId[3] = likes
        }
        val repository = ReadingListRepository(source)

        repository.deleteLikeBoxAndMoveToDefault(3)

        assertEquals(1, source.savedLikeInfoBatches.single().single().boxId)
        assertTrue(source.savedLikeInfoBatches.single().single().like)
        assertEquals(listOf(3), source.deletedLikeBoxIds)
    }

    @Test
    fun renameLikeBoxTrimsNameBeforeSaving() {
        val source = FakeReadingListDataSource().apply {
            savedLikeBoxes.add(ScpLikeBox(4, "Old"))
        }
        val repository = ReadingListRepository(source)

        repository.renameLikeBox(4, "  New name  ")

        assertEquals("New name", source.savedLikeBoxes.single().name)
    }

    @Test
    fun clearHistoryDelegatesToReadingDataSource() {
        val source = FakeReadingListDataSource()
        val repository = ReadingListRepository(source)

        repository.clearHistory()

        assertTrue(source.historyCleared)
    }

    @Test
    fun recordOpenedMovesLaterEntryToHistory() {
        val source = FakeReadingListDataSource().apply {
            records["/scp-010"] = ScpRecordModel("/scp-010", "SCP-010", LATER_TYPE)
        }
        val repository = ReadingListRepository(source)

        repository.recordOpened("/scp-010", "SCP-010")

        assertEquals(HISTORY_TYPE, source.records["/scp-010"]?.viewListType)
    }

    @Test
    fun setLikedPreservesReadStateAndMovesDocumentToSelectedBox() {
        val source = FakeReadingListDataSource().apply {
            likeInfo["/scp-011"] = ScpLikeModel(
                "/scp-011",
                "SCP-011",
                like = false,
                hasRead = true,
                boxId = 0
            )
        }
        val repository = ReadingListRepository(source)

        repository.setLiked("/scp-011", "SCP-011", boxId = 3)

        assertEquals(
            ScpLikeModel("/scp-011", "SCP-011", like = true, hasRead = true, boxId = 3),
            source.likeInfo["/scp-011"]
        )
    }

    @Test
    fun setUnlikedPreservesReadStateAndBox() {
        val source = FakeReadingListDataSource().apply {
            likeInfo["/scp-012"] = ScpLikeModel(
                "/scp-012",
                "SCP-012",
                like = true,
                hasRead = true,
                boxId = 4
            )
        }
        val repository = ReadingListRepository(source)

        repository.setUnliked("/scp-012", "SCP-012")

        assertEquals(
            ScpLikeModel("/scp-012", "SCP-012", like = false, hasRead = true, boxId = 4),
            source.likeInfo["/scp-012"]
        )
    }

    @Test
    fun reportsOnlyRealChangesSoPointsAreNotCountedTwice() {
        val repository = ReadingListRepository(FakeReadingListDataSource())
        val link = "/scp-013"

        assertEquals(listOf(true, false), List(2) { repository.setRead(link, "SCP-013", true) })
        assertEquals(listOf(true, false), List(2) { repository.setRead(link, "SCP-013", false) })
        assertFalse("本来就没读过", repository.setRead("/scp-014", "SCP-014", false))
        assertTrue(repository.setLiked(link, "SCP-013", 1))
        assertFalse("换收藏夹不算新收藏", repository.setLiked(link, "SCP-013", 2))
        assertEquals(listOf(true, false), List(2) { repository.setUnliked(link, "SCP-013") })
        assertEquals(listOf(true, false), List(2) { repository.addToLater(link, "SCP-013") })
        repository.recordOpened(link, "SCP-013")
        assertTrue("看过之后再加入待读", repository.addToLater(link, "SCP-013"))
    }

    @Test
    fun createLikeBoxSavesRequestedName() {
        val source = FakeReadingListDataSource()
        val repository = ReadingListRepository(source)

        repository.createLikeBox("Research")

        assertEquals(listOf(ScpLikeBox(0, "Research")), source.savedLikeBoxes)
    }
}

private class FakeReadingListDataSource : ReadingListDataSource {
    val likeInfo = mutableMapOf<String, ScpLikeModel>()
    val records = mutableMapOf<String, ScpRecordModel>()
    val savedLikeBoxes = mutableListOf<ScpLikeBox>()
    val likesByBoxId = mutableMapOf<Int, List<ScpLikeModel>>()
    val savedLikeInfoBatches = mutableListOf<List<ScpLikeModel>>()
    val deletedLikeBoxIds = mutableListOf<Int>()
    var historyCleared = false

    override fun getLikeInfo(link: String): ScpLikeModel? = likeInfo[link]

    override fun saveLikeInfo(info: ScpLikeModel) {
        likeInfo[info.link] = info
    }

    override fun saveLikeInfos(info: List<ScpLikeModel>) {
        savedLikeInfoBatches.add(info)
        info.forEach { likeInfo[it.link] = it }
    }

    override fun getRecord(link: String): ScpRecordModel? = records[link]

    override fun saveRecord(record: ScpRecordModel) {
        records[record.link] = record
    }

    override fun deleteRecord(link: String, viewType: Int) {
        if (records[link]?.viewListType == viewType) {
            records.remove(link)
        }
    }

    override fun clearHistory() {
        historyCleared = true
    }

    override fun getLikeBoxes(): List<ScpLikeBox> = savedLikeBoxes

    override fun getLikeBox(boxId: Int): ScpLikeBox? = savedLikeBoxes.find { it.id == boxId }

    override fun saveLikeBox(box: ScpLikeBox) {
        savedLikeBoxes.removeAll { it.id == box.id }
        savedLikeBoxes.add(box)
    }

    override fun deleteLikeBox(boxId: Int) {
        deletedLikeBoxIds.add(boxId)
        savedLikeBoxes.removeAll { it.id == boxId }
    }

    override fun getLikeListByBoxId(boxId: Int): List<ScpLikeModel> {
        return likesByBoxId[boxId].orEmpty()
    }
}
