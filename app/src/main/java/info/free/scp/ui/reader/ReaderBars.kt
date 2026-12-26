package info.free.scp.ui.reader

import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import info.free.scp.ui.common.BackButton
import info.free.scp.ui.common.ScpDropdownMenu
import info.free.scp.ui.common.ScpMenuItem
import info.free.scp.ui.common.SearchField
import info.free.scp.ui.nav.Navigator
import info.free.scp.ui.theme.MonoStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
internal fun ReaderTopBar(
    state: ReaderUiState,
    marks: ReaderMarks,
    actions: ReaderActions,
    scroll: ReaderScrollState,
    compact: Boolean,
    twoPane: Boolean,
    navigator: Navigator
) {
    val accent = MaterialTheme.colorScheme.primary
    val showTitle by remember { derivedStateOf { scroll.range > 0 && scroll.progress * scroll.range > 260 } }
    val titleAlpha by animateFloatAsState(if (showTitle || state.content !is ReaderContent.Article) 1f else 0f, label = "title")
    val isArticle = state.content is ReaderContent.Article
    Surface(color = MaterialTheme.colorScheme.background.copy(alpha = 0.97f)) {
        Column(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .drawBehind {
                    drawRect(
                        accent,
                        topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - 2.dp.toPx()),
                        size = Size(size.width * if (scroll.range > 0) scroll.progress else 0f, 2.dp.toPx())
                    )
                }
        ) {
            Row(
                Modifier.fillMaxWidth().height(ReaderTopBarHeight).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (twoPane) {
                    IconButton(onClick = { navigator.readerExpanded = !navigator.readerExpanded }) {
                        Icon(
                            if (navigator.readerExpanded) Icons.Outlined.CloseFullscreen else Icons.Outlined.OpenInFull,
                            contentDescription = if (navigator.readerExpanded) "恢复双栏" else "全屏阅读"
                        )
                    }
                } else BackButton(navigator::back)
                Text(
                    state.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp).alpha(titleAlpha)
                )
                if (!compact) {
                    if (isArticle) BarIcon(Icons.AutoMirrored.Outlined.FormatListBulleted, "目录", actions.onContents)
                    LikeButton(marks, actions)
                    BarIcon(
                        if (marks.read) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                        if (marks.read) "标为未读" else "标为已读", actions.onRead, marks.read
                    )
                    BarIcon(Icons.Outlined.Forum, "评论", actions.onComments)
                    if (isArticle) BarIcon(Icons.Outlined.AutoAwesome, "AI 解读", actions.onAnalysis)
                    if (isArticle) BarIcon(Icons.Outlined.FormatSize, "排版", actions.onStyle)
                }
                BarIcon(
                    if (marks.later) Icons.Filled.Schedule else Icons.Outlined.Schedule,
                    if (marks.later) "移出待读" else "加入待读", actions.onLater, marks.later
                )
                ReaderMenu(state, actions)
            }
        }
    }
}

@Composable
private fun BarIcon(icon: ImageVector, label: String, onClick: () -> Unit, active: Boolean = false) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = label,
            tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 点按收藏或取消，长按选收藏夹。 */
@Composable
private fun LikeButton(marks: ReaderMarks, actions: ReaderActions) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).combinedClickable(
            role = Role.Button, onClickLabel = if (marks.liked) "取消收藏" else "收藏",
            onLongClickLabel = "选择收藏夹", onLongClick = actions.onChooseBox, onClick = actions.onLike
        ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            if (marks.liked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = if (marks.liked) "已收藏" else "收藏",
            tint = if (marks.liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ReaderMenu(state: ReaderUiState, actions: ReaderActions) {
    var open by remember { mutableStateOf(false) }
    val isArticle = state.content is ReaderContent.Article
    Box {
        BarIcon(Icons.Outlined.MoreVert, "更多", { open = true })
        ScpDropdownMenu(open, { open = false }) {
            @Composable
            fun item(text: String, icon: ImageVector, action: () -> Unit) = ScpMenuItem(text, {
                open = false
                action()
            }, icon)
            if (isArticle) {
                item("页内查找", Icons.Outlined.FindInPage, actions.onFind)
                item("展开全部折叠内容", Icons.Outlined.UnfoldMore, actions.onExpandAll)
                item(if (state.traditional) "转为简体" else "转为繁体", Icons.Outlined.Translate, actions.onTraditional)
                HorizontalDivider()
            }
            item(if (state.content == ReaderContent.Web) "返回阅读模式" else "网页模式", Icons.Outlined.Language, actions.onWebMode)
            item(if (state.content == ReaderContent.Web) "刷新" else "联网获取最新正文", Icons.Outlined.Refresh, actions.onReload)
            item("在浏览器中打开", Icons.AutoMirrored.Outlined.OpenInNew, actions.onBrowser)
            HorizontalDivider()
            item("复制链接", Icons.Outlined.ContentCopy, actions.onCopyLink)
            item("分享链接", Icons.Outlined.Share, actions.onShareLink)
            if (isArticle) item("分享长图", Icons.Outlined.Image, actions.onShareImage)
        }
    }
}

@Composable
internal fun ReaderBottomBar(marks: ReaderMarks, actions: ReaderActions, articleShown: Boolean) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.98f)) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).height(ReaderBottomBarHeight),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomAction(Icons.AutoMirrored.Outlined.FormatListBulleted, "目录", actions.onContents, enabled = articleShown)
            BottomAction(
                if (marks.liked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                if (marks.liked) "已收藏" else "收藏", actions.onLike, active = marks.liked, onLongClick = actions.onChooseBox
            )
            BottomAction(
                if (marks.read) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle,
                if (marks.read) "已读" else "标为已读", actions.onRead, active = marks.read
            )
            BottomAction(Icons.Outlined.Forum, "评论", actions.onComments)
            BottomAction(Icons.Outlined.AutoAwesome, "解读", actions.onAnalysis, enabled = articleShown)
            BottomAction(Icons.Outlined.FormatSize, "排版", actions.onStyle, enabled = articleShown)
        }
    }
}

@Composable
private fun RowScope.BottomAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    active: Boolean = false,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null
) {
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        // 六个按钮在窄屏手机上平分宽度
        Modifier.weight(1f, fill = false).width(68.dp).fillMaxHeight().clip(MaterialTheme.shapes.medium)
            .combinedClickable(enabled = enabled, role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(label, color = color, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
    }
}

@Composable
internal fun FindBar(web: WebView, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf(0 to 0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(web) {
        web.setFindListener { active, count, _ -> result = (if (count == 0) 0 else active + 1) to count }
        focus.requestFocus()
    }
    LaunchedEffect(query) { if (query.isEmpty()) { web.clearMatches(); result = 0 to 0 } else web.findAllAsync(query) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SearchField(query, { query = it }, "查找正文", Modifier.weight(1f), focus) { web.findNext(true) }
            Text(
                "${result.first}/${result.second}", style = MonoStyle, fontSize = 12.sp,
                modifier = Modifier.padding(start = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            BarIcon(Icons.Outlined.KeyboardArrowUp, "上一处", { web.findNext(false) })
            BarIcon(Icons.Outlined.KeyboardArrowDown, "下一处", { web.findNext(true) })
            BarIcon(Icons.Outlined.Close, "关闭查找", {
                web.clearMatches()
                onClose()
            })
        }
    }
}

/** 长文右侧的滚动滑块：滚动时出现，可以拖动快速定位。 */
@Composable
internal fun FastScroller(scroll: ReaderScrollState, onScrollTo: (Int) -> Unit, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(scroll) { snapshotFlow { scroll.ticks }.collect { if (it > 0) shown = true } }
    LaunchedEffect(shown, scroll.dragging) {
        if (!shown || scroll.dragging) return@LaunchedEffect
        var seen = -1
        while (seen != scroll.ticks) {
            seen = scroll.ticks
            delay(1200)
        }
        shown = false
    }
    val alpha by animateFloatAsState(if (shown || scroll.dragging) 1f else 0f, label = "scroller")
    BoxWithConstraints(modifier.width(36.dp).fillMaxHeight()) {
        val density = LocalDensity.current
        val track = with(density) { maxHeight.roundToPx() }
        val thumb = with(density) { ThumbHeight.roundToPx() }
        // 不到四屏的文章不需要滑块
        if (scroll.range < track * 3 || alpha == 0f) return@BoxWithConstraints
        var top by remember { mutableStateOf(0f) }
        Box(
            Modifier
                .offset { IntOffset(0, FastScrollGeometry.thumbTop(scroll.progress, track, thumb).roundToInt()) }
                .size(36.dp, ThumbHeight)
                .alpha(alpha)
                .semantics { contentDescription = "滚动条，已读 ${ReadingScroll.percent(scroll.progress)}%" }
                .draggable(
                    rememberDraggableState { delta ->
                        top = (top + delta).coerceIn(0f, (track - thumb).toFloat())
                        onScrollTo(ReadingScroll.scrollOffset(FastScrollGeometry.progressAt(top, 0f, track, thumb), scroll.range))
                    },
                    Orientation.Vertical,
                    onDragStarted = {
                        top = FastScrollGeometry.thumbTop(scroll.progress, track, thumb)
                        scroll.dragging = true
                    },
                    onDragStopped = { scroll.dragging = false }
                ),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(
                Modifier.padding(end = 4.dp).size(if (scroll.dragging) 8.dp else 5.dp, ThumbHeight)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.75f), CircleShape)
            )
        }
    }
}

private val ThumbHeight = 52.dp

/** 上下两条栏。收起还是显示只在这里读：滚动中换个方向就会变，不该牵动整个页面。 */
@Composable
internal fun BoxScope.ReaderBars(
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
