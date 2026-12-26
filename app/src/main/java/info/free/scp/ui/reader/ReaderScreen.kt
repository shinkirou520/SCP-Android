package info.free.scp.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import info.free.scp.data.ai.AnalysisArticle
import info.free.scp.data.reading.UserLibrary
import info.free.scp.data.settings.AppSettings
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.LocalTwoPane
import info.free.scp.ui.theme.DayColors

@Composable
fun ReaderScreen(link: String, title: String, quote: String = "") {
    var opened by rememberSaveable { mutableStateOf(false) }
    val model = viewModel { ReaderViewModel(link, title, opened) }
    val analysis = viewModel(key = "analysis") { AnalysisViewModel() }
    val analysisList = rememberLazyListState()
    val state by model.state.collectAsStateWithLifecycle()
    val marks by model.marks.collectAsStateWithLifecycle()
    val settings by AppSettings.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val snackbar = LocalSnackbar.current
    val twoPane = LocalTwoPane.current
    val night = isSystemInDarkTheme()

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val page = rememberReaderPageState(quote)
        val compact = maxWidth < 600.dp
        val besides = maxWidth >= 840.dp
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val topInset = insets.calculateTopPadding() + ReaderTopBarHeight
        val bottomInset = insets.calculateBottomPadding() + if (compact) ReaderBottomBarHeight else 0.dp
        val isWeb = state.content == ReaderContent.Web

        // 原版样式按日间配色排，夜间由 WebView 整页加深；这里再给深色就会重复
        val colors = if (state.original) DayColors else MaterialTheme.colorScheme
        val look = remember(colors, settings.reader, night, state.original, topInset, bottomInset) {
            readerLook(colors, settings.reader, night && !state.original, topInset.value, bottomInset.value)
        }

        LoadPage(link, model, page, state, look)
        ListenToPage(link, model, page, state) { opened = true }
        val actions = rememberReaderActions(link, model, page)
        LaunchedEffect(model) {
            model.themeFound.collect {
                val chosen = snackbar.showSnackbar("作者为这篇设计了主题", "看原版", duration = SnackbarDuration.Long)
                if (chosen == SnackbarResult.ActionPerformed) actions.onOriginal(true)
            }
        }

        val article = (state.content as? ReaderContent.Article)?.let { content ->
            remember(link, state.title, content.html) { AnalysisArticle(link, state.title, content.html) }
        }
        val analysisActions = rememberAnalysisActions(model, page, analysisList, besides)

        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                ReaderPage(model, page, state, topInset, bottomInset)
                if (!page.capturing) {
                    FastScroller(
                        page.scroll,
                        onScrollTo = { page.web.scrollTo(0, it) },
                        modifier = Modifier.align(Alignment.CenterEnd)
                            .padding(top = topInset, bottom = bottomInset + 8.dp)
                    )
                    // 栏收起时，正文从状态栏下面滚过，垫一层底色保证时间、电量看得清
                    Box(
                        Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
                    )
                    ReaderBars(state, marks, actions, page.scroll, compact, twoPane, navigator, page.web, page.finding) { page.finding = false }
                }
            }
            ReaderSidePane(besides, page, model, analysis, article, analysisActions)
        }

        if (!besides) ReaderSideSheet(page, model, analysis, article, analysisActions)
        when (page.sheet) {
            ReaderSheet.CONTENTS -> ContentsSheet(
                page.toc, page.scroll,
                onGo = { page.web.evaluateJavascript("Reader.go($it)", null) },
                onTop = { page.web.evaluateJavascript("Reader.top()", null) },
                onDismiss = { page.sheet = ReaderSheet.NONE }
            )
            ReaderSheet.STYLE -> StyleSheet(
                settings, showWidth = !compact, original = state.original, onOriginal = actions.onOriginal, onDismiss = { page.sheet = ReaderSheet.NONE }
            )
            ReaderSheet.BOXES -> BoxSheet(marks.boxId, onDismiss = { page.sheet = ReaderSheet.NONE }) { box ->
                UserLibrary.like(link, state.title, box)
            }
            ReaderSheet.NONE -> Unit
        }
        page.image?.let { ImageViewer(it) { page.image = null } }
        if (page.capturing) CaptureProgress(page.captured) { page.capture?.cancel() }

        BackHandler(enabled = isWeb && page.webCanGoBack) { page.web.goBack() }
        BackHandler(enabled = page.finding) {
            page.web.clearMatches()
            page.finding = false
        }
    }
}

/** 弹窗在自己的窗口里，不会被截进长图。 */
@Composable
private fun CaptureProgress(progress: FloatState, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(dismissOnClickOutside = false), // 误触外面不取消，按返回或“取消”才停
        title = { Text("正在生成长图") },
        text = { LinearProgressIndicator({ progress.floatValue }, Modifier.fillMaxWidth(), drawStopIndicator = {}) },
        confirmButton = { TextButton(onClick = onCancel) { Text("取消") } }
    )
}
