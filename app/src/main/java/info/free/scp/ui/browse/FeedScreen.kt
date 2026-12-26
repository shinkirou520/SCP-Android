package info.free.scp.ui.browse

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import info.free.scp.ui.common.launchGuarded
import info.free.scp.data.feed.FeedKind
import info.free.scp.data.feed.FeedRepository
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.DocItem
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.NetworkError
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.rememberMarks
import info.free.scp.ui.home.toDocItem
import info.free.scp.ui.nav.LocalNavigator
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class FeedState(
    val kind: FeedKind,
    val items: List<DocItem> = emptyList(),
    val page: Int = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val ended: Boolean = false
)

class FeedViewModel(kind: FeedKind) : ViewModel() {
    private val mutableState = MutableStateFlow(FeedState(kind))
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    init {
        loadMore()
    }

    fun select(kind: FeedKind) {
        if (kind == state.value.kind) return
        job?.cancel()
        mutableState.value = FeedState(kind)
        loadMore()
    }

    /** 重新取第一页，成功后才替换现有内容。 */
    fun refresh() = load(page = 1)

    fun loadMore() {
        val current = state.value
        if (current.loading || current.ended) return
        load(current.page + 1)
    }

    private fun load(page: Int) {
        job?.cancel()
        mutableState.value = state.value.copy(loading = true, failed = false)
        job = launchGuarded({ mutableState.value = state.value.copy(loading = false, failed = true) }) {
            val current = state.value
            mutableState.value = FeedRepository.page(current.kind, page).fold(
                onSuccess = { models ->
                    val known = if (page == 1) emptyList() else current.items
                    // 榜单翻页期间可能有变动，同一篇不重复显示
                    val items = (known + models.map { it.toDocItem() }).distinctBy { it.link }
                    FeedState(current.kind, items, page, ended = items.size == known.size)
                },
                onFailure = { current.copy(loading = false, failed = true) }
            )
        }
    }
}

@Composable
fun FeedScreen(kind: FeedKind) {
    val model = viewModel { FeedViewModel(kind) }
    val state by model.state.collectAsStateWithLifecycle()
    FeedContent(state, model::select, model::refresh, model::loadMore)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedContent(state: FeedState, onSelect: (FeedKind) -> Unit, onRefresh: () -> Unit, onMore: () -> Unit) {
    val navigator = LocalNavigator.current
    val marks = rememberMarks()
    val list = rememberLazyListState()
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    LaunchedEffect(state.kind) { list.scrollToItem(0) }
    LaunchedEffect(list, state.items.size, state.failed) {
        if (state.failed) return@LaunchedEffect // 失败后由用户点重试，不在底部反复请求
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (state.items.isNotEmpty() && last >= state.items.size - 5) onMore()
        }
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { ScpTopBar(if (state.kind.ranked) "榜单" else "最近更新", navigator::back, scroll) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                val kinds = remember(state.kind.ranked) { FeedKind.entries.filter { it.ranked == state.kind.ranked } }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) { kinds.forEach { FilterChip(it == state.kind, { onSelect(it) }, { Text(it.title) }) } }
                val atTop by remember(list) { derivedStateOf { list.firstVisibleItemIndex == 0 } }
                PullToRefreshBox(
                    isRefreshing = state.loading && state.items.isNotEmpty() && atTop,
                    onRefresh = onRefresh, modifier = Modifier.weight(1f)
                ) {
                    when {
                        state.items.isNotEmpty() -> DocList(
                            state.items, marks, list, bottom = padding.calculateBottomPadding() + 24.dp, ranked = state.kind.ranked
                        ) { FeedFooter(state, onMore) }
                        state.failed -> NetworkError(onRefresh)
                        state.loading -> SkeletonRows(8)
                        else -> MessageState("暂无内容")
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedFooter(state: FeedState, onRetry: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
        when {
            state.failed -> TextButton(onClick = onRetry) { Text("加载失败，点击重试") }
            state.ended -> Text("没有更多了", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> CircularProgressIndicator()
        }
    }
}
