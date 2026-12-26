package info.free.scp.data.draft

import info.free.scp.bean.DraftModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DraftRepositoryTest {
    @Test
    fun createsNewDraftFromDefaultContent() {
        val source = FakeDraftDataSource()
        val repository = DraftRepository(source) { 1234L }

        val draft = repository.loadDraft(-1, "default title", "default content")

        assertEquals(DraftModel(0, 1234L, "default title", "default content"), draft)
    }

    @Test
    fun loadsExistingDraftWhenIdIsPositive() {
        val expected = DraftModel(7, 100L, "existing", "body")
        val source = FakeDraftDataSource().apply {
            drafts[7] = expected
        }
        val repository = DraftRepository(source) { 1234L }

        val draft = repository.loadDraft(7, "ignored", "ignored")

        assertEquals(expected, draft)
    }

    @Test
    fun startsBlankWhenTheDraftWasDeleted() {
        assertEquals(DraftModel(0, 1234L), DraftRepository(FakeDraftDataSource()) { 1234L }.loadDraft(7, "", ""))
    }

    @Test
    fun saveDraftUpdatesFieldsAndTimestamp() {
        val source = FakeDraftDataSource()
        val repository = DraftRepository(source) { 5678L }
        val draft = DraftModel(4, 100L, "old", "old body")

        source.drafts[4] = draft
        val saved = repository.saveDraft(draft, "new", "new body")

        assertEquals(DraftModel(4, 5678L, "new", "new body"), saved)
        assertEquals(saved, source.savedDrafts.single())
    }

    @Test
    fun deleteDraftDelegatesToDataSource() {
        val source = FakeDraftDataSource()
        val repository = DraftRepository(source)

        repository.deleteDraft(9)

        assertEquals(listOf(9), source.deletedDraftIds)
    }

    @Test
    fun savesNewDraftOnceThenEditsTheAssignedId() {
        val source = FakeDraftDataSource()
        val repository = DraftRepository(source)
        val opened = repository.loadDraft(0, "first", "text")
        val saved = repository.saveDraft(opened, "first", "text")
        repository.saveDraft(saved, "edited", "text")

        assertEquals(1, saved.draftId)
        assertEquals("edited", source.drafts.getValue(saved.draftId).title)
        assertEquals(listOf(0, 1), source.savedDrafts.map { it.draftId })
    }

    @Test
    fun editingADeletedDraftDoesNotReinsertIt() {
        val source = FakeDraftDataSource()
        val repository = DraftRepository(source)
        assertThrows(IllegalStateException::class.java) {
            repository.saveDraft(DraftModel(4, 100L), "title", "text")
        }
        assertEquals(emptyMap<Int, DraftModel>(), source.drafts)
    }

}

internal class FakeDraftDataSource : DraftDataSource {
    val drafts = mutableMapOf<Int, DraftModel>()
    val savedDrafts = mutableListOf<DraftModel>()
    val deletedDraftIds = mutableListOf<Int>()
    var failure: Exception? = null

    override fun getDraftList(): Flow<List<DraftModel>> = flowOf(drafts.values.toList())

    override fun getDraft(draftId: Int): DraftModel? = failure?.let { throw it } ?: drafts[draftId]

    override fun insertDraft(draft: DraftModel): Int {
        failure?.let { throw it }
        check(draft.draftId == 0)
        val id = (drafts.keys.maxOrNull() ?: 0) + 1
        savedDrafts.add(draft.copy())
        drafts[id] = draft.copy(draftId = id)
        return id
    }

    override fun updateDraft(draft: DraftModel) {
        failure?.let { throw it }
        if (draft.draftId !in drafts) throw DraftDeletedException()
        savedDrafts.add(draft.copy())
        drafts[draft.draftId] = draft.copy()
    }

    override fun deleteDraft(draftId: Int) {
        deletedDraftIds.add(draftId)
        drafts.remove(draftId)
    }
}
