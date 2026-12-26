package info.free.scp.data.draft

import kotlinx.coroutines.flow.Flow
import info.free.scp.bean.DraftModel
import info.free.scp.db.AppInfoDatabase

class DraftDeletedException : IllegalStateException("该草稿已被删除")

interface DraftDataSource {
    fun getDraftList(): Flow<List<DraftModel>>
    fun getDraft(draftId: Int): DraftModel?
    fun insertDraft(draft: DraftModel): Int
    fun updateDraft(draft: DraftModel)
    fun deleteDraft(draftId: Int)
}

class RoomDraftDataSource : DraftDataSource {
    private val draftDao get() = AppInfoDatabase.getInstance().draftDao()

    override fun getDraftList(): Flow<List<DraftModel>> {
        return draftDao.getAllDraft()
    }

    override fun getDraft(draftId: Int): DraftModel? {
        return draftDao.getDraft(draftId)
    }

    override fun insertDraft(draft: DraftModel): Int {
        val id = draftDao.insert(draft.lastModifyTime, draft.title, draft.content)
        check(id in 1..Int.MAX_VALUE.toLong()) { "无法分配草稿 ID" }
        return id.toInt()
    }

    override fun updateDraft(draft: DraftModel) {
        if (draftDao.update(draft) != 1) throw DraftDeletedException()
    }

    override fun deleteDraft(draftId: Int) {
        draftDao.delete(draftId)
    }
}

class DraftRepository(
    private val dataSource: DraftDataSource = RoomDraftDataSource(),
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    val draftList: Flow<List<DraftModel>> get() = dataSource.getDraftList()

    /** 草稿已被删除时也从空白开始。 */
    fun loadDraft(draftId: Int, defaultTitle: String, defaultContent: String): DraftModel =
        (if (draftId > 0) dataSource.getDraft(draftId) else null)
            ?: DraftModel(draftId = 0, lastModifyTime = nowProvider(), title = defaultTitle, content = defaultContent)

    fun saveDraft(draft: DraftModel, title: String, content: String): DraftModel {
        val saved = draft.copy(title = title, content = content, lastModifyTime = nowProvider())
        if (saved.draftId == 0) {
            saved.draftId = dataSource.insertDraft(saved)
        } else {
            dataSource.updateDraft(saved)
        }
        return saved
    }

    fun deleteDraft(draftId: Int) {
        dataSource.deleteDraft(draftId)
    }
}
