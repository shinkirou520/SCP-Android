package info.free.scp.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.ui.common.BackButton
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.SearchField
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.rememberMarks
import info.free.scp.ui.common.toDocItem
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest

data class SearchState(
    val keyword: String = "",
    val fullText: Boolean = false,
    val entries: List<CatalogEntry> = emptyList(),
    /** 1 表示搜索完成。 */
    val progress: Float = 1f,
    /** 本地还没有下载正文，全文搜索用不了。 */
    val missingDetail: Boolean = false
)

class SearchViewModel(initial: String) : ViewModel() {
    private val mutableQuery = MutableStateFlow(initial)
    val query = mutableQuery.asStateFlow()
    private val mutableFullText = MutableStateFlow(false)
    val fullText = mutableFullText.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val state = combine(query, fullText) { text, full -> text.trim() to full }
        .transformLatest { (keyword, full) ->
            if (keyword.isEmpty()) {
                emit(SearchState(fullText = full))
                return@transformLatest
            }
            // 边输入边搜；全文搜索要扫整个正文库，等久一点再开始
            delay(if (full) 500 else 150)
            emitAll(if (full) searchFullText(keyword) else flow {
                emit(SearchState(keyword, entries = CatalogRepository.search(keyword)))
            })
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchState())

    private suspend fun searchFullText(keyword: String): Flow<SearchState> =
        if (!CatalogRepository.hasDetailSearch()) flowOf(SearchState(keyword, fullText = true, missingDetail = true))
        else CatalogRepository.searchDetail(keyword).map { SearchState(keyword, true, it.entries, it.progress) }

    fun setQuery(text: String) {
        mutableQuery.value = text
    }

    fun setFullText(enabled: Boolean) {
        mutableFullText.value = enabled
    }
}

@Composable
fun SearchScreen(initial: String) {
    val model = viewModel { SearchViewModel(initial) }
    val query by model.query.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val fullText by model.fullText.collectAsStateWithLifecycle()
    SearchContent(query, state, fullText, model::setQuery, model::setFullText)
}

@Composable
internal fun SearchContent(
    query: String,
    state: SearchState,
    fullText: Boolean,
    onQuery: (String) -> Unit,
    onFullText: (Boolean) -> Unit
) {
    val navigator = LocalNavigator.current
    val marks = rememberMarks()
    val focus = remember { FocusRequester() }
    // 只在第一次进来时弹键盘，从文章返回时不弹
    var focused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!focused && query.isEmpty()) focus.requestFocus()
        focused = true
    }
    val list = rememberLazyListState()
    val items = remember(state.entries) { state.entries.map { it.toDocItem() } }
    Scaffold(
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton(navigator::back)
                    SearchField(query, onQuery, "编号或标题，如 173、cn 1000", focusRequester = focus)
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(!fullText, { onFullText(false) }, { Text("标题") })
                    FilterChip(fullText, { onFullText(true) }, { Text("正文") })
                    if (state.keyword.isNotEmpty() && !state.missingDetail) {
                        Text(
                            if (state.progress < 1f) "已找到 ${items.size} 篇，搜索中" else "${items.size} 篇",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                if (state.progress < 1f) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth(), drawStopIndicator = {})
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding()) {
                when {
                    state.missingDetail -> MessageState(
                        "还没有离线正文", message = "搜索正文需要先把正文下载到本地", action = "去下载",
                        onAction = { navigator.push(Route.Data) }
                    )
                    query.isBlank() -> MessageState(
                        "搜索全部文档", message = "输入编号会直接列出对应文档。切换到“正文”可以在已下载的全文里查找。",
                        icon = Icons.Outlined.Search
                    )
                    items.isEmpty() && (state.progress < 1f || state.keyword != query.trim()) -> SkeletonRows(6)
                    items.isEmpty() -> MessageState("没有找到“${state.keyword}”",
                        message = if (state.fullText) null else "可以换个写法，或者切换到“正文”搜索")
                    else -> DocList(items, marks, list, bottom = padding.calculateBottomPadding() + 24.dp, highlight = state.keyword)
                }
            }
        }
    }
}
