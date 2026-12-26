package info.free.scp.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import info.free.scp.Startup
import info.free.scp.bean.FeedModel
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.feed.FeedIndexUiState
import info.free.scp.data.feed.FeedKind
import info.free.scp.data.feed.FeedSectionState
import info.free.scp.ui.common.DocItem
import info.free.scp.ui.common.DocMenu
import info.free.scp.ui.common.DocRow
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.OutlinedPanel
import info.free.scp.ui.common.SectionHeader
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.rememberDocMenu
import info.free.scp.ui.common.rememberMarks
import info.free.scp.ui.common.splitTitle
import info.free.scp.ui.common.toDocItem
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import info.free.scp.ui.theme.MonoStyle
import kotlinx.coroutines.delay

fun FeedModel.toDocItem(): DocItem = DocItem(
    link = link,
    title = title,
    rating = rating,
    meta = listOfNotNull(author, createdTime, comments?.let { "$it 评论" }).joinToString(" · ").ifEmpty { null }
)

@Composable
fun HomeScreen(model: HomeViewModel = viewModel { HomeViewModel() }) {
    val feed by model.feed.collectAsStateWithLifecycle()
    val picks by model.picks.collectAsStateWithLifecycle()
    val continuing by model.continuing.collectAsStateWithLifecycle()
    // 首次安装要把内置目录解出来，约几秒；平时很快就好，不闪这一行
    val preparing by produceState(false) {
        delay(400)
        value = !Startup.catalogReady.value
        Startup.awaitCatalog()
        value = false
    }
    HomeContent(feed, picks, continuing, onRetryFeed = model::loadFeed, onShuffle = model::shufflePicks, preparing = preparing)
}

@Composable
internal fun HomeContent(
    feed: FeedIndexUiState,
    picks: List<CatalogEntry>,
    continuing: List<ReadingItem>,
    onRetryFeed: () -> Unit,
    onShuffle: () -> Unit,
    preparing: Boolean = false
) {
    val navigator = LocalNavigator.current
    // 上次没加载成功（例如当时断网），回到首页时再试
    LaunchedEffect(Unit) { if (feed.create == FeedSectionState.Failed) onRetryFeed() }
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val twoColumns = maxWidth >= 700.dp
            LazyColumn(
                Modifier.widthIn(max = 1200.dp).fillMaxSize(),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp)
            ) {
                item(key = "header") { HomeHeader(twoColumns) { navigator.push(Route.Search()) } }
                item(key = "shortcuts") { Shortcuts(navigator::push) }
                if (preparing) item(key = "preparing") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("正在准备目录，稍后就能浏览和搜索", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (continuing.isNotEmpty()) {
                    item(key = "continue") {
                        SectionHeader("继续阅读", action = "历史", onAction = {
                            navigator.select(info.free.scp.ui.nav.Tab.LIBRARY)
                        })
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(continuing, key = { it.link }) { item ->
                                ContinueCard(item) { navigator.openFromList(item.link, item.title) }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
                val latest = listOf(
                    Triple(FeedKind.LATEST_CREATED, "最近原创", feed.create),
                    Triple(FeedKind.LATEST_TRANSLATED, "最近翻译", feed.translate)
                )
                if (feed.create == FeedSectionState.Failed && feed.translate == FeedSectionState.Failed) {
                    item(key = "offline") {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            InsetHeader("最近更新", "重试", onRetryFeed)
                            OutlinedPanel(Modifier.fillMaxWidth()) {
                                Text(
                                    "没能取到最近更新，请检查网络。目录和已下载的正文不受影响。", Modifier.padding(16.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else if (twoColumns) {
                    item(key = "latest") {
                        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            latest.forEach { (kind, title, state) ->
                                Column(Modifier.weight(1f)) { FeedSection(kind, title, state, onRetryFeed) }
                            }
                        }
                    }
                } else latest.forEach { (kind, title, state) ->
                    item(key = title) {
                        Column(Modifier.padding(horizontal = 16.dp)) { FeedSection(kind, title, state, onRetryFeed) }
                    }
                }
                if (picks.isNotEmpty()) {
                    item(key = "picks") {
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            InsetHeader("随便看看", "换一批", onShuffle)
                            DocPanel(picks.map { it.toDocItem() }, twoColumns)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeHeader(wide: Boolean, onSearch: () -> Unit) {
    val title = @Composable {
        Column {
            Text("SCP 基金会", style = MaterialTheme.typography.headlineMedium)
            Text(
                "控制 · 收容 · 保护", style = MaterialTheme.typography.bodySmall, letterSpacing = 2.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (wide) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            title()
            Spacer(Modifier.weight(1f))
            SearchEntry(onSearch, Modifier.width(380.dp))
        }
    } else {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            title()
            SearchEntry(onSearch, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SearchEntry(onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick, modifier = modifier.height(52.dp), shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "编号、标题或正文", Modifier.padding(start = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Shortcuts(open: (Route) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Shortcut("随机", Icons.Outlined.Casino, Modifier.weight(1f)) { open(Route.Random) }
        Shortcut("榜单", Icons.AutoMirrored.Outlined.TrendingUp, Modifier.weight(1f)) { open(Route.Feed(FeedKind.TOP_ALL)) }
        Shortcut("标签", Icons.Outlined.Tag, Modifier.weight(1f)) { open(Route.Tags) }
    }
}

@Composable
private fun Shortcut(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick, modifier = modifier.height(52.dp), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            Icon(icon, contentDescription = null)
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun ContinueCard(item: ReadingItem, onClick: () -> Unit) {
    val (number, name) = splitTitle(item.title)
    OutlinedPanel(Modifier.width(220.dp)) {
        Column(Modifier.clickable(role = Role.Button, onClick = onClick).padding(16.dp)) {
            Text(
                number ?: "故事", style = MonoStyle, fontSize = 13.sp, maxLines = 1,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                name.ifEmpty { item.title }, Modifier.padding(top = 2.dp),
                style = MaterialTheme.typography.titleMedium, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis
            )
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator({ item.progress }, Modifier.weight(1f), drawStopIndicator = {})
                Text(
                    "${(item.progress * 100).toInt()}%", Modifier.padding(start = 10.dp), style = MonoStyle, fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 所在列已经有边距，标题和卡片边缘对齐。 */
@Composable
private fun InsetHeader(title: String, action: String, onAction: () -> Unit) {
    SectionHeader(title, Modifier.padding(top = 8.dp), inset = 4.dp, action = action, onAction = onAction)
}

@Composable
private fun FeedSection(kind: FeedKind, title: String, state: FeedSectionState, onRetry: () -> Unit) {
    val navigator = LocalNavigator.current
    InsetHeader(title, "更多") { navigator.push(Route.Feed(kind)) }
    when (state) {
        FeedSectionState.Loading -> OutlinedPanel { SkeletonRows(3) }
        FeedSectionState.Empty -> OutlinedPanel { MessageState("暂无内容") }
        FeedSectionState.Failed -> OutlinedPanel {
            MessageState("加载失败", message = "请检查网络后重试", icon = Icons.Outlined.CloudOff, action = "重试", onAction = onRetry)
        }
        is FeedSectionState.Content -> DocPanel(state.items.take(5).map { it.toDocItem() }, twoColumns = false)
    }
}

@Composable
private fun DocPanel(items: List<DocItem>, twoColumns: Boolean) {
    val navigator = LocalNavigator.current
    val marks = rememberMarks()
    val menu = rememberDocMenu()
    OutlinedPanel {
        Column {
            items.chunked(if (twoColumns) 2 else 1).forEachIndexed { index, row ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Row {
                    row.forEach { item ->
                        DocRow(item, { navigator.openFromList(item.link, item.title) }, Modifier.weight(1f),
                            marks.of(item.link), onLongClick = { menu.show(item) })
                    }
                    if (twoColumns && row.size == 1) Box(Modifier.weight(1f))
                }
            }
        }
    }
    DocMenu(menu, marks)
}
