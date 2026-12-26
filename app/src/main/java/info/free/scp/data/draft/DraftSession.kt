package info.free.scp.data.draft

import info.free.scp.bean.DraftModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

data class DraftText(val title: String, val content: String)

enum class DraftSaving {
    SAVED, PENDING, FAILED,

    /** 草稿在别处被删除了，不再保存，也不会重新建出来。 */
    GONE
}

/**
 * 一篇草稿从打开到离开的编辑过程。停下输入片刻就保存，一直不停也定时保存。
 * 读写都在 [writer] 上排队执行，所以不会重复插入、旧内容盖住新内容，也不会把删掉的草稿写回来。
 * [lasting] 不随页面结束，离开时最后一次保存靠它完成。
 */
internal class DraftSession(
    private val id: Int,
    private val drafts: DraftRepository,
    private val scope: CoroutineScope,
    private val lasting: CoroutineScope,
    private val writer: CoroutineDispatcher
) {
    private val mutableText = MutableStateFlow<DraftText?>(null)
    /** null 表示还在读。 */
    val text = mutableText.asStateFlow()

    private val mutableSaving = MutableStateFlow(DraftSaving.SAVED)
    val saving = mutableSaving.asStateFlow()

    private val mutableId = MutableStateFlow(id)
    /** 新草稿第一次保存后才有编号；进程被回收后靠它找回同一篇。 */
    val draftId = mutableId.asStateFlow()

    private val mutableUnreadable = MutableStateFlow(false)
    val unreadable = mutableUnreadable.asStateFlow()

    // 只在 writer 上读写
    private var saved: DraftModel? = null
    private var deleted = false

    init {
        load()
        scope.launch {
            @OptIn(FlowPreview::class)
            text.filterNotNull().let { merge(it.debounce(QUIET), it.sample(AT_MOST)) }.collect { save() }
        }
    }

    fun load(): Job = scope.launch(writer) {
        mutableUnreadable.value = false
        try {
            val draft = drafts.loadDraft(id, "", "")
            saved = draft
            mutableText.value = DraftText(draft.title, draft.content)
        } catch (_: Exception) {
            mutableUnreadable.value = true // 读不出来时不给空白页，免得另存出一篇
        }
    }

    fun edit(text: DraftText) {
        mutableText.value = text
        if (mutableSaving.value != DraftSaving.GONE) mutableSaving.value = DraftSaving.PENDING
    }

    /** 没有改动不写。[onFailure] 供离开页面后仍要告诉用户时使用。 */
    fun save(onFailure: (Exception) -> Unit = {}): Job = lasting.launch(writer) {
        val latest = text.value ?: return@launch
        val current = saved ?: return@launch
        if (deleted) return@launch
        try {
            if (current.title != latest.title || current.content != latest.content) {
                saved = drafts.saveDraft(current, latest.title, latest.content).also { mutableId.value = it.draftId }
            }
            // 保存期间又有新输入时，仍然算没存完
            if (text.value == latest) mutableSaving.value = DraftSaving.SAVED
        } catch (_: DraftDeletedException) {
            deleted = true
            mutableSaving.value = DraftSaving.GONE
        } catch (failure: Exception) {
            mutableSaving.value = DraftSaving.FAILED
            onFailure(failure)
        }
    }

    fun delete(onFailure: (Exception) -> Unit = {}): Job = lasting.launch(writer) {
        deleted = true
        try {
            saved?.draftId?.takeIf { it > 0 }?.let(drafts::deleteDraft)
        } catch (failure: Exception) {
            onFailure(failure)
        }
    }

    companion object {
        const val QUIET = 1_500L
        const val AT_MOST = 10_000L
    }
}
