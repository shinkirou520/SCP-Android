package info.free.scp.ui.reader

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import info.free.scp.data.detail.DetailLinkResolver
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.guarded
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val READY_TIMEOUT = 12_000L

/** 把文章交给页面，并跟着设置换颜色和字号。 */
@Composable
internal fun LoadPage(link: String, model: ReaderViewModel, page: ReaderPageState, state: ReaderUiState, look: ReaderLook) {
    val currentLook by rememberUpdatedState(look)
    // 繁简、原版/统一样式、内容变化才重新加载；颜色和字号走下面的 look 直接推给页面
    LaunchedEffect(state.content, state.traditional, state.original) {
        when (val content = state.content) {
            is ReaderContent.Article -> {
                page.ready = false
                val composed = currentLook
                val shown = state
                guarded(model::showFailure) {
                    val body = ArticleLoader.body(link, content.html, shown.traditional)
                    val html = withContext(Dispatchers.Default) {
                        ReaderHtml.compose(body, shown.frame, composed, shown.traditional, model.position, shown.author.takeIf { shown.original })
                    }
                    page.web.showArticle(html, link, darken = shown.original)
                }
            }
            ReaderContent.Web -> {
                page.ready = false
                page.web.showSite(DetailLinkResolver.toFullUrl(link))
            }
            else -> page.ready = false
        }
    }
    LaunchedEffect(look, page.ready) {
        if (page.ready && !page.web.webMode) page.web.evaluateJavascript(look.script(), null)
    }
}

/** 接收页面发来的消息：排好了、滚到哪了、点了什么。 */
@Composable
internal fun ListenToPage(link: String, model: ReaderViewModel, page: ReaderPageState, state: ReaderUiState, onOpened: () -> Unit) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val activity = LocalActivity.current
    val density = LocalDensity.current
    val openUrl: (Uri) -> Unit = { uri -> openReaderLink(uri, state, navigator, context) { page.image = it } }
    val currentOpenUrl by rememberUpdatedState(openUrl)
    val barsPolicy = remember(density) {
        with(density) { ReadingBarsPolicy(24.dp.roundToPx(), 48.dp.roundToPx(), 32.dp.roundToPx()) }
    }
    val onReady = {
        page.ready = true
        model.onShown()
        onOpened()
        barsPolicy.reset()
        page.scroll.barsVisible = true
        if (page.pendingQuote.isNotEmpty()) page.showQuote(context, page.pendingQuote, model.state.value.traditional)
        page.pendingQuote = ""
    }
    // 正文已经交给页面，却迟迟没有报告排好（作者脚本拖住等）：先显示出来，不让人一直等着占位图
    LaunchedEffect(state.content, state.traditional, state.original) {
        if (state.content !is ReaderContent.Article) return@LaunchedEffect
        delay(READY_TIMEOUT)
        if (!page.ready) onReady()
    }
    DisposableEffect(page.web) {
        page.web.onAsk = { selected ->
            page.draft.value = "“${selected.take(300)}”是什么意思？"
            page.side = SidePanel.ANALYSIS
        }
        page.web.onScroll = { y, range ->
            barsPolicy.onScrolled(y - page.scroll.y, y, range, page.scroll.dragging)?.let { page.scroll.barsVisible = it }
            page.scroll.update(y, range)
        }
        page.web.onLink = { currentOpenUrl(it) }
        page.web.onWebPage = { url, loading, failed ->
            page.ready = !loading
            if (!loading && !failed && normalizeLink(url) == normalizeLink(link)) {
                model.markOpened()
                onOpened()
            }
            page.webCanGoBack = page.web.canGoBack()
        }
        page.web.onRendererGone = { activity?.recreate() }
        page.web.onMessage = { message ->
            when (message.optString("t")) {
                "ready" -> onReady()
                // 截长图时在自动滚动，不是读到了那里
                "position" -> if (!page.capturing) model.savePosition(message)
                "sizes" -> model.saveImageSizes(ImageSizes.parse(message.optJSONArray("list")))
                "image" -> page.image = message.optString("src")
                "tap" -> page.scroll.barsVisible = !page.scroll.barsVisible
            }
        }
        onDispose { model.onHidden() }
    }
    // 退到后台后随时可能被系统结束，先把位置存好
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { page.web.askPosition { model.saveLastPosition(it) } }
}

/** 正文所在的 WebView，和还没排好、打不开时盖在上面的内容。 */
@Composable
internal fun ReaderPage(model: ReaderViewModel, page: ReaderPageState, state: ReaderUiState, topInset: Dp, bottomInset: Dp) {
    val isWeb = state.content == ReaderContent.Web
    val contentAlpha by animateFloatAsState(if (page.ready || isWeb) 1f else 0f, label = "article")
    AndroidView(
        factory = { page.web },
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
        else -> if (!page.ready && !isWeb) SkeletonRows(6, Modifier.padding(top = topInset + 16.dp))
    }
}
