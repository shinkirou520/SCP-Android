package info.free.scp.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTextInput
import info.free.scp.data.ai.Analysis
import info.free.scp.data.ai.AnalysisProgress
import info.free.scp.data.ai.AnalysisStage
import info.free.scp.data.ai.Citation
import info.free.scp.data.ai.Claim
import info.free.scp.data.ai.ClaimKind
import info.free.scp.data.ai.Reach
import info.free.scp.data.ai.Section
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.ui.browse.SearchContent
import info.free.scp.ui.browse.SearchMode
import info.free.scp.ui.browse.SearchState
import info.free.scp.ui.browse.SmartState
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.rememberNavigator
import info.free.scp.ui.reader.AnalysisActions
import info.free.scp.ui.reader.AnalysisContent
import info.free.scp.ui.reader.AnalysisUiState
import info.free.scp.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 高频变化只该重组变了的那一小块：边收边显示、打字、扫描进度都不能牵动已有的列表。 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2400dp-notnight-xhdpi", application = android.app.Application::class)
class RecompositionTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(content: @Composable () -> Unit) = rule.setContent {
        AppTheme(false, false) {
            CompositionLocalProvider(LocalNavigator provides rememberNavigator(), LocalSnackbar provides SnackbarHostState()) { content() }
        }
    }

    private fun claim(text: String) = Claim(text, ClaimKind.FACT, listOf(Citation("/scp-173", "SCP-173", 1, text, text, main = true)))
    private fun analysis(question: String) =
        Analysis(question, listOf(Section("要点", listOf(claim("$question 甲"), claim("$question 乙")))), emptyList(), emptyList(), "model", false)

    private val state = mutableStateOf(AnalysisUiState(related = 2, length = 5000, items = List(3) { analysis("问题 $it") }))

    private fun showAnalysis() {
        val actions = AnalysisActions(LazyListState(), mutableStateOf(""), {}, {}, {})
        show { AnalysisContent(state.value, true, "Service", actions, null, {}, {}, {}, Reach.SHALLOW, {}) }
        rule.waitForIdle()
    }

    @Test
    fun streamingLeavesFinishedAnswersAlone() {
        showAnalysis()
        val counts = RecompositionCounter.count {
            var claims = emptyList<Claim>()
            repeat(10) { step ->
                claims = claims + claim("新结论 $step")
                state.value = state.value.copy(running = AnalysisUiState.Running("新问题",
                    AnalysisProgress(AnalysisStage.WRITING, sections = listOf(Section("要点", claims)))))
                rule.waitForIdle()
            }
        }
        assertTrue("$counts", counts.getValue("AnalysisContent") >= 10)
        assertEquals("$counts", null, counts["AnalysisCard"])
        // 已经显示的结论不随后面的结论重组，每条只在出现时执行
        assertTrue("$counts", counts.getValue("ClaimRow") <= 12)
    }

    @Test
    fun typingAQuestionOnlyTouchesTheInput() {
        showAnalysis()
        val counts = RecompositionCounter.count {
            "它是谁写的".forEach {
                rule.onNode(hasSetTextAction()).performTextInput(it.toString())
                rule.waitForIdle()
            }
        }
        assertTrue("$counts", counts.getValue("QuestionBar") >= 5)
        assertEquals("$counts", null, counts["AnalysisContent"])
        assertEquals("$counts", null, counts["AnalysisCard"])
    }

    @Test
    fun searchProgressLeavesTheResultsAlone() {
        fun entries() = List(8) { CatalogEntry(it, it, "SCP-$it - 标题", "/scp-$it", 0) }
        val search = mutableStateOf(SearchState("遗忘", SearchMode.BODY, entries(), 0f))
        show { SearchContent("遗忘", search.value, SearchMode.BODY, SmartState(), true, {}, {}, {}, {}) }
        rule.waitForIdle()
        val counts = RecompositionCounter.count {
            repeat(10) {
                search.value = search.value.copy(entries = entries(), progress = (it + 1) / 10f)
                rule.waitForIdle()
            }
        }
        assertTrue("$counts", counts.getValue("SearchContent") >= 10)
        assertEquals("$counts", null, counts["DocList"])
        assertEquals("$counts", null, counts["DocRow"])
    }
}
