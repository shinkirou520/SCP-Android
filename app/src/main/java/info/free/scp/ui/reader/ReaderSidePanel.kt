package info.free.scp.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import info.free.scp.data.ai.AnalysisArticle
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import kotlinx.coroutines.launch

/** 引文、相关文章和设置点了之后去哪。面板盖住正文时（[besides] 为 false）先收起来。 */
@Composable
internal fun rememberAnalysisActions(model: ReaderViewModel, page: ReaderPageState, list: LazyListState, besides: Boolean): AnalysisActions {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val currentBesides by rememberUpdatedState(besides)
    return remember(model, page) { AnalysisActions(
        list, page.draft,
        onCitation = { citation ->
            if (!currentBesides) page.side = SidePanel.NONE
            if (!citation.main) navigator.openLinked(citation.link, citation.title, citation.quote)
            else page.showQuote(context, citation.quote, model.state.value.traditional) {
                if (!currentBesides) scope.launch {
                    val chosen = snackbar.showSnackbar("已跳到引文所在的位置", "回到解读", duration = SnackbarDuration.Long)
                    if (chosen == SnackbarResult.ActionPerformed) page.side = SidePanel.ANALYSIS
                }
            }
        },
        onDocument = { doc ->
            if (!currentBesides) page.side = SidePanel.NONE
            navigator.openLinked(doc.link, doc.title)
        },
        onSettings = {
            if (!currentBesides) page.side = SidePanel.NONE
            navigator.push(Route.AiSettings)
        }
    ) }
}

/** 平板上右侧的一栏。 */
@Composable
internal fun RowScope.ReaderSidePane(
    visible: Boolean, page: ReaderPageState, model: ReaderViewModel, analysis: AnalysisViewModel, article: AnalysisArticle?, analysisActions: AnalysisActions
) {
    val navigator = LocalNavigator.current
    AnimatedVisibility(
        visible && page.side != SidePanel.NONE,
        enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()
    ) {
        // 收起的动画里仍然显示刚才那一个
        val shown = remember { mutableStateOf(page.side) }.apply { if (page.side != SidePanel.NONE) value = page.side }.value
        Row(Modifier.width(if (shown == SidePanel.ANALYSIS) 400.dp else 360.dp).fillMaxHeight()) {
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (shown == SidePanel.COMMENTS) CommentPane(model, onClose = { page.side = SidePanel.NONE }, onLogin = { navigator.push(Route.WebLogin) })
            else article?.let { AnalysisPane(analysis, it, analysisActions, onClose = { page.side = SidePanel.NONE }) }
        }
    }
}

/** 手机上从底部升起的同一个面板。 */
@Composable
internal fun ReaderSideSheet(
    page: ReaderPageState, model: ReaderViewModel, analysis: AnalysisViewModel, article: AnalysisArticle?, analysisActions: AnalysisActions
) {
    val navigator = LocalNavigator.current
    when (page.side) {
        SidePanel.COMMENTS -> CommentSheet(model, onDismiss = { page.side = SidePanel.NONE }, onLogin = {
            page.side = SidePanel.NONE
            navigator.push(Route.WebLogin)
        })
        SidePanel.ANALYSIS -> article?.let { AnalysisSheet(analysis, it, analysisActions, onDismiss = { page.side = SidePanel.NONE }) }
        SidePanel.NONE -> Unit
    }
}
