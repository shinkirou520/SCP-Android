package info.free.scp.data.draft

import info.free.scp.bean.DraftModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DraftSessionTest {
    private val source = FakeDraftDataSource()

    private fun TestScope.open(id: Int = 0) =
        DraftSession(id, DraftRepository(source) { 1L }, backgroundScope, this, StandardTestDispatcher(testScheduler)).also { runCurrent() }

    private fun DraftSession.type(content: String) = edit(DraftText("标题", content))

    @Test fun savesShortlyAfterTypingStopsAndOnlyOnce() = runTest {
        val session = open()
        advanceTimeBy(60_000)
        assertTrue("没有输入时不建草稿", source.savedDrafts.isEmpty())

        listOf("一", "一二", "一二三").forEach {
            session.type(it)
            advanceTimeBy(300)
        }
        assertTrue(source.savedDrafts.isEmpty())
        assertEquals(DraftSaving.PENDING, session.saving.value)
        advanceTimeBy(DraftSession.QUIET)
        assertEquals(listOf("一二三"), source.savedDrafts.map { it.content })
        assertEquals(DraftSaving.SAVED, session.saving.value)

        // 离开页面时没有新改动，不重复写
        session.save()
        advanceTimeBy(60_000)
        assertEquals(1, source.savedDrafts.size)
    }

    @Test fun nonStopTypingIsSavedPeriodicallyIntoTheSameDraft() = runTest {
        val session = open()
        repeat(120) {
            session.type("字".repeat(it + 1))
            advanceTimeBy(500) // 一分钟没有停过
        }
        assertTrue("${source.savedDrafts.size} 次", source.savedDrafts.size in 5..7)
        session.save()
        runCurrent()
        assertEquals("只有一篇草稿", setOf(1), source.drafts.keys)
        assertEquals(120, source.drafts.getValue(1).content.length)
        assertEquals(1, session.draftId.value)
    }

    @Test fun deletingWinsOverPendingSaves() = runTest {
        source.drafts[7] = DraftModel(7, 1L, "旧", "旧内容")
        val session = open(7)
        session.type("改了一半")
        session.delete()
        session.save() // 离开页面时还会再存一次
        advanceTimeBy(60_000)
        assertTrue(source.drafts.isEmpty())
        assertTrue(source.savedDrafts.isEmpty())
    }

    @Test fun aDraftDeletedElsewhereIsNotWrittenBack() = runTest {
        source.drafts[7] = DraftModel(7, 1L, "旧", "旧内容")
        val session = open(7)
        source.drafts.remove(7)
        session.type("继续写")
        advanceTimeBy(5_000)
        assertEquals(DraftSaving.GONE, session.saving.value)
        session.type("再写")
        advanceTimeBy(5_000)
        assertTrue(source.drafts.isEmpty())
    }

    @Test fun failuresAreShownAndTheNextSaveRecovers() = runTest {
        val session = open()
        source.failure = IOException("磁盘已满")
        session.type("内容")
        advanceTimeBy(5_000)
        assertEquals(DraftSaving.FAILED, session.saving.value)
        var told: String? = null
        session.save { told = it.message }
        runCurrent()
        assertEquals("磁盘已满", told)

        source.failure = null
        session.save()
        runCurrent()
        assertEquals(DraftSaving.SAVED, session.saving.value)
        assertEquals("内容", source.drafts.getValue(1).content)
    }

    @Test fun anUnreadableDraftIsNotReplacedByABlankOne() = runTest {
        source.drafts[7] = DraftModel(7, 1L, "旧", "旧内容")
        source.failure = IOException("读取失败")
        val session = open(7)
        assertTrue(session.unreadable.value)
        assertEquals(null, session.text.value)
        source.failure = null
        session.load()
        runCurrent()
        assertEquals(DraftText("旧", "旧内容"), session.text.value)
    }
}
