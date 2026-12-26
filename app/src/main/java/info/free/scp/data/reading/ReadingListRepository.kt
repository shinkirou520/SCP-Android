package info.free.scp.data.reading

import info.free.scp.SCPConstants.HISTORY_TYPE
import info.free.scp.SCPConstants.LATER_TYPE
import info.free.scp.bean.ScpLikeBox
import info.free.scp.bean.ScpLikeModel
import info.free.scp.bean.ScpRecordModel
import info.free.scp.db.AppInfoDatabase
import info.free.scp.util.normalizeLink
import java.util.Date

interface ReadingListDataSource {
    fun getLikeInfo(link: String): ScpLikeModel?
    fun saveLikeInfo(info: ScpLikeModel)
    fun saveLikeInfos(info: List<ScpLikeModel>)
    fun getRecord(link: String): ScpRecordModel?
    fun saveRecord(record: ScpRecordModel)
    fun deleteRecord(link: String, viewType: Int)
    fun clearHistory()
    fun getLikeBoxes(): List<ScpLikeBox>
    fun getLikeBox(boxId: Int): ScpLikeBox?
    fun saveLikeBox(box: ScpLikeBox)
    fun deleteLikeBox(boxId: Int)
    fun getLikeListByBoxId(boxId: Int): List<ScpLikeModel>
}

class RoomReadingListDataSource : ReadingListDataSource {
    private val likeDao get() = AppInfoDatabase.getInstance().likeAndReadDao()
    private val recordDao get() = AppInfoDatabase.getInstance().readRecordDao()

    override fun getLikeInfo(link: String) = likeDao.getInfoByLink(normalizeLink(link))
    override fun saveLikeInfo(info: ScpLikeModel) = likeDao.save(info.copy(link = normalizeLink(info.link)))
    override fun saveLikeInfos(info: List<ScpLikeModel>) =
        likeDao.saveAll(info.map { it.copy(link = normalizeLink(it.link)) })
    override fun getRecord(link: String) = recordDao.getInfoByLink(normalizeLink(link))
    override fun saveRecord(record: ScpRecordModel) = recordDao.save(record.copy(link = normalizeLink(record.link)))
    override fun deleteRecord(link: String, viewType: Int) = recordDao.delete(normalizeLink(link), viewType)
    override fun clearHistory() = recordDao.clearHistory()
    override fun getLikeBoxes() = likeDao.getLikeBox()
    override fun getLikeBox(boxId: Int) = likeDao.getLikeBoxById(boxId)
    override fun saveLikeBox(box: ScpLikeBox) = likeDao.saveLikeBox(box)
    override fun deleteLikeBox(boxId: Int) = likeDao.deleteLikeBoxById(boxId)
    override fun getLikeListByBoxId(boxId: Int) = likeDao.getLikeListByBoxId(boxId)
}

/** 收藏、已读、待读和历史的写入规则。同步执行，界面通过 [UserLibrary] 在 IO 线程调用。 */
class ReadingListRepository(
    private val dataSource: ReadingListDataSource = RoomReadingListDataSource(),
    private val now: () -> Date = ::Date
) {
    private fun likeInfo(link: String, title: String) = dataSource.getLikeInfo(link)
        ?: ScpLikeModel(normalizeLink(link), title, like = false, hasRead = false, boxId = 0)

    /** 只写有变化的，返回写之前的状态。 */
    private fun change(link: String, title: String, change: (ScpLikeModel) -> ScpLikeModel): ScpLikeModel {
        val before = likeInfo(link, title)
        val after = change(before)
        if (after != before) dataSource.saveLikeInfo(after)
        return before
    }

    // 下面几个返回状态是不是真的变了，积分只在变了的时候加减

    fun setRead(link: String, title: String, read: Boolean): Boolean = change(link, title) { it.copy(hasRead = read) }.hasRead != read

    /** 换收藏夹不算新收藏。 */
    fun setLiked(link: String, title: String, boxId: Int): Boolean = !change(link, title) { it.copy(like = true, boxId = boxId) }.like

    /** 取消收藏只清收藏标记，已读状态保留。 */
    fun setUnliked(link: String, title: String): Boolean = change(link, title) { it.copy(like = false) }.like

    fun addToLater(link: String, title: String): Boolean {
        val known = dataSource.getRecord(link)?.viewListType == LATER_TYPE
        dataSource.saveRecord(ScpRecordModel(link, title, LATER_TYPE, now()))
        return !known
    }

    fun removeFromLater(link: String) = dataSource.deleteRecord(link, LATER_TYPE)

    fun removeFromHistory(link: String) = dataSource.deleteRecord(link, HISTORY_TYPE)

    /** 打开文档：写入历史并刷新时间；原来在待读里的随之移出（同一主键）。 */
    fun recordOpened(link: String, title: String) {
        val known = title.ifBlank { dataSource.getRecord(link)?.title ?: link }
        dataSource.saveRecord(ScpRecordModel(link, known, HISTORY_TYPE, now()))
    }

    fun clearHistory() = dataSource.clearHistory()

    fun ensureDefaultBox() {
        if (dataSource.getLikeBoxes().isEmpty()) dataSource.saveLikeBox(ScpLikeBox(DEFAULT_BOX_ID, "默认收藏夹"))
    }

    fun createLikeBox(name: String) {
        if (name.isNotBlank()) dataSource.saveLikeBox(ScpLikeBox(0, name.trim()))
    }

    fun renameLikeBox(boxId: Int, name: String) {
        if (name.isBlank()) return
        dataSource.getLikeBox(boxId)?.let { dataSource.saveLikeBox(it.copy(name = name.trim())) }
    }

    fun deleteLikeBoxAndClear(boxId: Int) = emptyBox(boxId) { it.copy(boxId = UNFILED_BOX_ID, like = false) }

    fun deleteLikeBoxAndMoveToDefault(boxId: Int) = emptyBox(boxId) { it.copy(boxId = DEFAULT_BOX_ID) }

    private fun emptyBox(boxId: Int, change: (ScpLikeModel) -> ScpLikeModel) {
        if (boxId == DEFAULT_BOX_ID) return
        dataSource.saveLikeInfos(dataSource.getLikeListByBoxId(boxId).map(change))
        dataSource.deleteLikeBox(boxId)
    }

    companion object {
        private const val UNFILED_BOX_ID = 0
        const val DEFAULT_BOX_ID = 1
    }
}
