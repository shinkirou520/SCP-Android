package info.free.scp.ui.reader

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import info.free.scp.bean.CommentModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CommentListTest {
    @get:Rule val rule = createComposeRule()

    private fun comments(page: Int) = (1..10).map { CommentModel("第 $page 页第 $it 条", "", "甲", "", emptyList()) }

    @Test fun reachingTheEndLoadsTheNextPageUntilItFails() {
        var state by mutableStateOf(CommentState.Loaded(comments(1), 1, 3, "https://example.com"))
        var asked = 0
        rule.setContent { Box(Modifier.height(300.dp)) { CommentList(state) { asked++ } } }
        rule.waitForIdle()
        assertEquals("还没滑到底，不提前请求", 0, asked)

        val list = rule.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("正在加载第 2 页，共 3 页"))
        rule.waitForIdle()
        assertEquals(1, asked)

        state = state.copy(comments = state.comments + comments(2), page = 2)
        rule.waitForIdle()
        list.performScrollToNode(hasText("第 2 页第 10 条"))
        list.performScrollToNode(hasText("正在加载第 3 页，共 3 页"))
        rule.waitForIdle()
        assertEquals(2, asked)

        state = state.copy(moreFailed = true)
        rule.waitForIdle()
        assertEquals("失败后不自动重试", 2, asked)
        rule.onNode(hasText("第 3 页没有加载出来，点击重试")).performClick()
        assertEquals(3, asked)

        state = state.copy(comments = state.comments + comments(3), page = 3, moreFailed = false)
        rule.waitForIdle()
        rule.onNode(hasText("共 3 页", substring = true)).assertDoesNotExist()
    }
}
