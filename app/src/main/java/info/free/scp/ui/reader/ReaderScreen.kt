package info.free.scp.ui.reader

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.data.ai.AnalysisArticle
import info.free.scp.data.detail.DetailLinkResolver
import info.free.scp.data.reading.UserLibrary
import info.free.scp.data.settings.AppSettings
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.guarded
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.LocalTwoPane
import info.free.scp.ui.nav.Navigator
import info.free.scp.ui.nav.Route
import info.free.scp.ui.theme.DayColors
import info.free.scp.util.copyText
import info.free.scp.util.normalizeLink
import info.free.scp.util.openInBrowser
import info.free.scp.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal val ReaderTopBarHeight = 56.dp
internal val ReaderBottomBarHeight = 64.dp

internal enum class ReaderSheet { NONE, CONTENTS, STYLE, BOXES }

data class TocItem(val index: Int, val level: Int, val text: String, val current: Boolean)

@Composable
fun ReaderScreen(link: String, title: String, quote: String = "") {
    var opened by rememberSaveable { mutableStateOf(false) }
    val model = viewModel { ReaderViewModel(link, title, opened) }
    val state by model.state.collectAsStateWithLifecycle()
    val marks by model.marks.collectAsStateWithLifecycle()
    val settings by AppSettings.state.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val activity = LocalActivity.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val twoPane = LocalTwoPane.current
    val night = isSystemInDarkTheme()

    var sheet by remember { mutableStateOf(ReaderSheet.NONE) }
    var side by rememberSaveable { mutableStateOf(SidePanel.NONE) }
    val analysis = viewModel(key = "analysis") { AnalysisViewModel() }
    val analysisList = rememberLazyListState()
    // 只有输入框读它，打字时不牵动整个页面
    val draft = rememberSaveable { mutableStateOf("") }
    var pendingQuote by rememberSaveable { mutableStateOf(quote) }
    var finding by remember { mutableStateOf(false) }
    var image by remember { mutableStateOf<String?>(null) }
    var toc by remember { mutableStateOf<List<TocItem>>(emptyList()) }
    var capturing by remember { mutableStateOf(false) }
    val captured = remember { mutableFloatStateOf(0f) }
    var capture by remember { mutableStateOf<Job?>(null) }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val compact = maxWidth < 600.dp
        val besides = maxWidth >= 840.dp
        val currentBesides by rememberUpdatedState(besides)
        val insets = WindowInsets.safeDrawing.asPaddingValues()
        val topInset = insets.calculateTopPadding() + ReaderTopBarHeight
        val bottomInset = insets.calculateBottomPadding() + if (compact) ReaderBottomBarHeight else 0.dp
        val isWeb = state.content == ReaderContent.Web

        // 原版样式按日间配色排，夜间由 WebView 整页加深；这里再给深色就会重复
        val colors = if (state.original) DayColors else MaterialTheme.colorScheme
        val look = remember(colors, settings.reader, night, state.original, topInset, bottomInset) {
            readerLook(colors, settings.reader, night && !state.original, topInset.value, bottomInset.value)
        }
        val currentLook by rememberUpdatedState(look)

        val web = remember { WebViewPool.obtain(context) }
        val scroll = remember { ReaderScrollState() }
        var pageReady by remember { mutableStateOf(false) }
        var webCanGoBack by remember { mutableStateOf(false) }

        // 繁简、原版/统一样式、内容变化才重新加载；颜色和字号走下面的 look 直接推给页面
        LaunchedEffect(state.content, state.traditional, state.original) {
            when (val content = state.content) {
                is ReaderContent.Article -> {
                    pageReady = false
                    val composed = currentLook
                    val shown = state
                    guarded(model::showFailure) {
                        val body = ArticleLoader.body(link, content.html, shown.traditional)
                        val html = withContext(Dispatchers.Default) {
                            ReaderHtml.compose(body, shown.frame, composed, shown.traditional, model.position, shown.author.takeIf { shown.original })
                        }
                        web.showArticle(html, link, darken = shown.original)
                    }
                }
                ReaderContent.Web -> {
                    pageReady = false
                    web.showSite(DetailLinkResolver.toFullUrl(link))
                }
                else -> pageReady = false
            }
        }
        LaunchedEffect(look, pageReady) {
            if (pageReady && !web.webMode) web.evaluateJavascript(look.script(), null)
        }

        val openUrl: (Uri) -> Unit = { uri -> openReaderLink(uri, state, navigator, context) { image = it } }
        val currentOpenUrl by rememberUpdatedState(openUrl)
        val barsPolicy = remember(density) {
            with(density) { ReadingBarsPolicy(24.dp.roundToPx(), 48.dp.roundToPx(), 32.dp.roundToPx()) }
        }
        // 正文转成繁体显示时，引文也要转过去才找得到
        val showQuote: (String, () -> Unit) -> Unit = { text, onFound ->
            val shown = if (model.state.value.traditional) ReaderHtml.toTraditional(text) else text
            web.evaluateJavascript("Reader.quote(${JSONObject.quote(shown)})") { found ->
                if (found == "true") onFound() else context.toast("页面上没有找到这句话，可能在作者嵌入的框架里")
            }
        }
        val onReady = {
            pageReady = true
            model.onShown()
            opened = true
            barsPolicy.reset()
            scroll.barsVisible = true
            if (pendingQuote.isNotEmpty()) showQuote(pendingQuote) { }
            pendingQuote = ""
        }
        // 正文已经交给页面，却迟迟没有报告排好（作者脚本拖住等）：先显示出来，不让人一直等着占位图
        LaunchedEffect(state.content, state.traditional, state.original) {
            if (state.content !is ReaderContent.Article) return@LaunchedEffect
            delay(READY_TIMEOUT)
            if (!pageReady) onReady()
        }
        DisposableEffect(web) {
            web.onAsk = { selected ->
                draft.value = "“${selected.take(300)}”是什么意思？"
                side = SidePanel.ANALYSIS
            }
            web.onScroll = { y, range ->
                barsPolicy.onScrolled(y - scroll.y, y, range, scroll.dragging)?.let { scroll.barsVisible = it }
                scroll.update(y, range)
            }
            web.onLink = { currentOpenUrl(it) }
            web.onWebPage = { url, loading, failed ->
                pageReady = !loading
                if (!loading && !failed && normalizeLink(url) == normalizeLink(link)) {
                    model.markOpened()
                    opened = true
                }
                webCanGoBack = web.canGoBack()
            }
            web.onRendererGone = { activity?.recreate() }
            web.onMessage = { message ->
                when (message.optString("t")) {
                    "ready" -> onReady()
                    // 截长图时在自动滚动，不是读到了那里
                    "position" -> if (!capturing) model.savePosition(message)
                    "sizes" -> model.saveImageSizes(ImageSizes.parse(message.optJSONArray("list")))
                    "image" -> image = message.optString("src")
                    "tap" -> scroll.barsVisible = !scroll.barsVisible
                }
            }
            onDispose { model.onHidden() }
        }
        // 退到后台后随时可能被系统结束，先把位置存好
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { web.askPosition { model.saveLastPosition(it) } }

        val setOriginal: (Boolean) -> Unit = { original ->
            scope.launch { if (!model.setOriginal(original)) context.toast("没能取到原页面的样式，请检查网络") }
        }
        LaunchedEffect(model) {
            model.themeFound.collect {
                val chosen = snackbar.showSnackbar("作者为这篇设计了主题", "看原版", duration = SnackbarDuration.Long)
                if (chosen == SnackbarResult.ActionPerformed) setOriginal(true)
            }
        }

        // 整页共用一份，状态在点按时才读；每次重组都换新的话，两条栏和面板里的卡片全要跟着重组
        val actions = remember(model, web, activity) { ReaderActions(
            onContents = {
                web.evaluateJavascript("Reader.toc()") { result ->
                    toc = parseToc(result)
                    sheet = ReaderSheet.CONTENTS
                }
            },
            onLike = {
                if (model.marks.value.liked) UserLibrary.unlike(link, model.state.value.title)
                else {
                    UserLibrary.like(link, model.state.value.title)
                    scope.launch {
                        val chosen = snackbar.showSnackbar("已加入默认收藏夹", "换收藏夹", duration = SnackbarDuration.Short)
                        if (chosen == SnackbarResult.ActionPerformed) sheet = ReaderSheet.BOXES
                    }
                }
            },
            onChooseBox = { sheet = ReaderSheet.BOXES },
            onRead = {
                val read = !model.marks.value.read
                UserLibrary.setRead(link, model.state.value.title, read)
                scope.launch {
                    val undone = snackbar.showSnackbar(if (read) "已标为已读" else "已标为未读", "撤销", duration = SnackbarDuration.Short)
                    if (undone == SnackbarResult.ActionPerformed) UserLibrary.setRead(link, model.state.value.title, !read)
                }
            },
            onLater = { UserLibrary.setLater(link, model.state.value.title, !model.marks.value.later) },
            onComments = { side = if (side == SidePanel.COMMENTS) SidePanel.NONE else SidePanel.COMMENTS },
            onAnalysis = { side = if (side == SidePanel.ANALYSIS) SidePanel.NONE else SidePanel.ANALYSIS },
            onStyle = { sheet = ReaderSheet.STYLE },
            onFind = {
                web.evaluateJavascript("window.Reader&&Reader.expandAll()", null)
                finding = true
            },
            onExpandAll = { web.evaluateJavascript("window.Reader&&Reader.expandAll()", null) },
            onTraditional = { model.setTraditional(!model.state.value.traditional) },
            onWebMode = model::toggleWeb,
            onReload = { if (model.state.value.content == ReaderContent.Web) web.reload() else model.load(forceOnline = true) },
            onBrowser = { context.openInBrowser(DetailLinkResolver.toFullUrl(link)) },
            onCopyLink = { context.copyText(DetailLinkResolver.toFullUrl(link)) },
            onShareLink = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, "${model.state.value.title}\n${DetailLinkResolver.toFullUrl(link)}")
                context.startActivity(Intent.createChooser(send, null))
            },
            onShareImage = {
                val host = activity
                if (host != null && !capturing) {
                    capturing = true
                    captured.floatValue = 0f
                    capture = scope.launch {
                        try {
                            ReaderCapture.shareLongImage(host, web, model.state.value.title) { captured.floatValue = it }?.let { context.toast(it) }
                        } finally {
                            capturing = false
                        }
                    }
                }
            }
        ) }

        val article = (state.content as? ReaderContent.Article)?.let { content ->
            remember(link, state.title, content.html) { AnalysisArticle(link, state.title, content.html) }
        }
        val analysisActions = remember(model, web) { AnalysisActions(
            analysisList, draft,
            onCitation = { citation ->
                if (!currentBesides) side = SidePanel.NONE
                if (!citation.main) navigator.openLinked(citation.link, citation.title, citation.quote)
                else showQuote(citation.quote) {
                    if (!currentBesides) scope.launch {
                        val chosen = snackbar.showSnackbar("已跳到引文所在的位置", "回到解读", duration = SnackbarDuration.Long)
                        if (chosen == SnackbarResult.ActionPerformed) side = SidePanel.ANALYSIS
                    }
                }
            },
            onDocument = { doc ->
                if (!currentBesides) side = SidePanel.NONE
                navigator.openLinked(doc.link, doc.title)
            },
            onSettings = {
                if (!currentBesides) side = SidePanel.NONE
                navigator.push(Route.AiSettings)
            }
        ) }

        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val contentAlpha by animateFloatAsState(if (pageReady || isWeb) 1f else 0f, label = "article")
                AndroidView(
                    factory = { web },
                    onRelease = { released -> WebViewPool.release(released, model::saveLastPosition) },
                    modifier = Modifier.fillMaxSize()
                        // 原站页面自己没有留白，网页模式下要让开上下栏
                        .padding(
                            top = if (isWeb) topInset else 0.dp,
                            bottom = if (isWeb) bottomInset else 0.dp
                        )
                        .alpha(contentAlpha)
                )
                when (val content = state.content) {
                    is ReaderContent.Unavailable -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MessageState(
                            content.title, message = content.message, icon = Icons.Outlined.CloudOff,
                            action = "重试", onAction = { model.load() },
                            secondAction = "网页模式".takeIf { content.canTryWeb }, onSecondAction = model::toggleWeb
                        )
                    }
                    else -> if (!pageReady && !isWeb) SkeletonRows(6, Modifier.padding(top = topInset + 16.dp))
                }
                if (!capturing) {
                    FastScroller(
                        scroll,
                        onScrollTo = { web.scrollTo(0, it) },
                        modifier = Modifier.align(Alignment.CenterEnd)
                            .padding(top = topInset, bottom = bottomInset + 8.dp)
                    )
                    // 栏收起时，正文从状态栏下面滚过，垫一层底色保证时间、电量看得清
                    Box(
                        Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                            .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
                    )
                    ReaderBars(state, marks, actions, scroll, compact, twoPane, navigator, web, finding) { finding = false }
                }
            }
            AnimatedVisibility(
                besides && side != SidePanel.NONE,
                enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()
            ) {
                // 收起的动画里仍然显示刚才那一个
                val shown = remember { mutableStateOf(side) }.apply { if (side != SidePanel.NONE) value = side }.value
                Row(Modifier.width(if (shown == SidePanel.ANALYSIS) 400.dp else 360.dp).fillMaxHeight()) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    if (shown == SidePanel.COMMENTS) CommentPane(model, onClose = { side = SidePanel.NONE }, onLogin = { navigator.push(Route.WebLogin) })
                    else article?.let { AnalysisPane(analysis, it, analysisActions, onClose = { side = SidePanel.NONE }) }
                }
            }
        }

        if (!besides) when (side) {
            SidePanel.COMMENTS -> CommentSheet(model, onDismiss = { side = SidePanel.NONE }, onLogin = {
                side = SidePanel.NONE
                navigator.push(Route.WebLogin)
            })
            SidePanel.ANALYSIS -> article?.let { AnalysisSheet(analysis, it, analysisActions, onDismiss = { side = SidePanel.NONE }) }
            SidePanel.NONE -> Unit
        }
        when (sheet) {
            ReaderSheet.CONTENTS -> ContentsSheet(
                toc, scroll,
                onGo = { web.evaluateJavascript("Reader.go($it)", null) },
                onTop = { web.evaluateJavascript("Reader.top()", null) },
                onDismiss = { sheet = ReaderSheet.NONE }
            )
            ReaderSheet.STYLE -> StyleSheet(
                settings, showWidth = !compact, original = state.original, onOriginal = setOriginal, onDismiss = { sheet = ReaderSheet.NONE }
            )
            ReaderSheet.BOXES -> BoxSheet(marks.boxId, onDismiss = { sheet = ReaderSheet.NONE }) { box ->
                UserLibrary.like(link, state.title, box)
            }
            ReaderSheet.NONE -> Unit
        }
        image?.let { ImageViewer(it) { image = null } }
        if (capturing) CaptureProgress(captured) { capture?.cancel() }

        BackHandler(enabled = isWeb && webCanGoBack) { web.goBack() }
        BackHandler(enabled = finding) {
            web.clearMatches()
            finding = false
        }
    }
}

/** 上下两条栏。收起还是显示只在这里读：滚动中换个方向就会变，不该牵动整个页面。 */
@Composable
private fun BoxScope.ReaderBars(
    state: ReaderUiState,
    marks: ReaderMarks,
    actions: ReaderActions,
    scroll: ReaderScrollState,
    compact: Boolean,
    twoPane: Boolean,
    navigator: Navigator,
    web: ReaderWebView,
    finding: Boolean,
    onFindClosed: () -> Unit
) {
    val articleShown = state.content is ReaderContent.Article
    val visible = scroll.barsVisible || finding || !articleShown
    AnimatedVisibility(
        visible, Modifier.align(Alignment.TopCenter),
        enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()
    ) {
        if (finding) FindBar(web, onFindClosed)
        else ReaderTopBar(state, marks, actions, scroll, compact, twoPane, navigator)
    }
    if (compact) AnimatedVisibility(
        visible && !finding, Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()
    ) { ReaderBottomBar(marks, actions, articleShown) }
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

private const val READY_TIMEOUT = 12_000L

private fun openReaderLink(
    uri: Uri,
    state: ReaderUiState,
    navigator: Navigator,
    context: android.content.Context,
    showImage: (String) -> Unit
) {
    when (val target = readerLinkTarget(uri.toString())) {
        ReaderLink.Previous -> state.previous?.let { navigator.replaceReader(it.link, it.title) }
        ReaderLink.Next -> state.next?.let { navigator.replaceReader(it.link, it.title) }
        is ReaderLink.Tag -> navigator.push(Route.TagDocs(Uri.decode(target.name)))
        is ReaderLink.Document -> navigator.openLinked(target.link)
        is ReaderLink.Image -> showImage(target.url)
        is ReaderLink.External -> context.openInBrowser(target.url)
        ReaderLink.Ignored -> Unit
    }
}

internal sealed interface ReaderLink {
    data object Previous : ReaderLink
    data object Next : ReaderLink
    data class Tag(val name: String) : ReaderLink
    data class Document(val link: String) : ReaderLink
    data class Image(val url: String) : ReaderLink
    data class External(val url: String) : ReaderLink
    data object Ignored : ReaderLink
}

private val imageFile = Regex("\\.(png|jpe?g|gif|webp|svg)$", RegexOption.IGNORE_CASE)

/** 站内文章在应用里打开；论坛、文件、系统页和外站交给浏览器。 */
internal fun readerLinkTarget(url: String): ReaderLink {
    val own = "${ReaderHtml.SCHEME}://"
    if (url.startsWith(own)) {
        val target = url.removePrefix(own)
        return when {
            target.startsWith("tag/") -> ReaderLink.Tag(target.removePrefix("tag/"))
            target.startsWith("previous") -> ReaderLink.Previous
            target.startsWith("next") -> ReaderLink.Next
            else -> ReaderLink.Ignored
        }
    }
    if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return ReaderLink.Ignored
    val clean = url.substringBefore('#').substringBefore('?')
    if (imageFile.containsMatchIn(clean)) return ReaderLink.Image(url.replaceFirst("http://", "https://", ignoreCase = true))
    val host = clean.substringAfter("://").substringBefore('/').lowercase()
    if (host != SCP_SITE_URL.substringAfter("://")) return ReaderLink.External(url)
    val path = normalizeLink(clean)
    return when {
        path.isEmpty() -> ReaderLink.External(url)
        path.startsWith("/forum") || path.startsWith("/local--") || path.startsWith("/system:") ||
            path.startsWith("/feed/") || path.startsWith("/user:") -> ReaderLink.External(url)
        else -> ReaderLink.Document(path)
    }
}

private fun parseToc(result: String?): List<TocItem> = try {
    val array = JSONArray(JSONTokener(result).nextValue() as String)
    List(array.length()) {
        val item = array.getJSONObject(it)
        TocItem(item.getInt("i"), item.getInt("level"), item.getString("text"), item.getBoolean("current"))
    }
} catch (_: Exception) {
    emptyList()
}

/** 评论和 AI 解读共用一个位置：手机上是底部面板，平板上是右侧一栏。 */
private enum class SidePanel { NONE, COMMENTS, ANALYSIS }

/** 滚动状态。进度只在绘制阶段读取，滚动时不触发重组。 */
class ReaderScrollState {
    var y = 0
        private set
    var range by mutableIntStateOf(0)
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var barsVisible by mutableStateOf(true)
    var dragging by mutableStateOf(false)

    /** 每次滚动 +1，供快速滚动条决定显示多久。 */
    var ticks by mutableIntStateOf(0)
        private set

    fun update(y: Int, range: Int) {
        this.y = y
        this.range = range
        progress = ReadingScroll.progress(y, range)
        ticks++
    }
}

internal class ReaderActions(
    val onContents: () -> Unit,
    val onLike: () -> Unit,
    val onChooseBox: () -> Unit,
    val onRead: () -> Unit,
    val onLater: () -> Unit,
    val onComments: () -> Unit,
    val onAnalysis: () -> Unit,
    val onStyle: () -> Unit,
    val onFind: () -> Unit,
    val onExpandAll: () -> Unit,
    val onTraditional: () -> Unit,
    val onWebMode: () -> Unit,
    val onReload: () -> Unit,
    val onBrowser: () -> Unit,
    val onCopyLink: () -> Unit,
    val onShareLink: () -> Unit,
    val onShareImage: () -> Unit
)
