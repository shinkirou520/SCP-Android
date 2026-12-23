package info.free.scp.data.feed

import info.free.scp.bean.FeedModel
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedIndexStateTest {
    private val item = FeedModel("SCP-CN-001", "/scp-cn-001", "24 Nov 2026 10:00", rating = 3)
    private val failure = Result.failure<List<FeedModel>>(RuntimeException("net"))

    @Test
    fun resultDecidesTheSection() {
        val loading = FeedSectionState.Loading
        assertEquals(FeedSectionState.Content(listOf(item)), loading.finish(Result.success(listOf(item))))
        assertEquals(FeedSectionState.Empty, loading.finish(Result.success(emptyList())))
        assertEquals(FeedSectionState.Failed, loading.finish(failure))
    }

    @Test
    fun retryShowsLoadingButKeepsContent() {
        val shown = FeedSectionState.Content(listOf(item))
        assertEquals(FeedIndexUiState(shown, FeedSectionState.Loading), FeedIndexUiState(shown, FeedSectionState.Failed).beginLoad())
        assertEquals(shown, shown.finish(failure))
        assertEquals(shown, FeedSectionState.Failed.beginLoad().finish(Result.success(listOf(item))))
    }
}
