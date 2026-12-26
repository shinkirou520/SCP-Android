package info.free.scp.ui.browse

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import info.free.scp.ui.common.guarded
import info.free.scp.ui.common.launchGuarded
import info.free.scp.data.ai.AiException
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.SmartResult
import info.free.scp.data.ai.SmartSearch
import info.free.scp.data.ai.SmartStage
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
import kotlinx.coroutines.Job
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

enum class SearchMode(val label: String, val hint: String) {
    TITLE("标题", "编号或标题，如 173、cn 1000"),
    BODY("正文", "正文里的词句"),
    /** 描述内容，由 AI 在目录里挑选。 */
    SMART("智能", "描述想找的文章")
}

data class SearchState(
    val keyword: String = "",
    val mode: SearchMode = SearchMode.TITLE,
    val entries: List<CatalogEntry> = emptyList(),
    /** 1 表示搜索完成。 */
    val progress: Float = 1f,
    /** 本地还没有下载正文，全文搜索用不了。 */
    val missingDetail: Boolean = false,
    /** 读数据库出错的原因。 */
    val failure: String? = null
)

/** 智能搜索只在提交后才请求，输入过程中不变。[result] 为 null 且没有 [failure] 时还没有搜过。 */
data class SmartState(val question: String = "", val result: SmartResult? = null, val failure: String? = null) {
    val running: Boolean get() = failure == null && result != null && result.stage != SmartStage.DONE
}

class SearchViewModel(initial: String, private val smart: SmartSearch = SmartSearch()) : ViewModel() {
    private val mutableQuery = MutableStateFlow(initial)
    val query = mutableQuery.asStateFlow()
    private val mutableMode = MutableStateFlow(SearchMode.TITLE)
    val mode = mutableMode.asStateFlow()
    private val mutableSmart = MutableStateFlow(SmartState())
    val smartState = mutableSmart.asStateFlow()
    private var asking: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val state = combine(query, mode) { text, mode -> text.trim() to mode }
        .transformLatest { (keyword, mode) ->
            if (keyword.isEmpty() || mode == SearchMode.SMART) {
                emit(SearchState(mode = mode))
                return@transformLatest
            }
            // 边输入边搜；全文搜索要扫整个正文库，等久一点再开始
            delay(if (mode == SearchMode.BODY) 500 else 150)
            var failed: String? = null
            guarded({ failed = it.message ?: it.javaClass.simpleName }) {
                if (mode == SearchMode.BODY) emitAll(searchFullText(keyword))
                else emit(SearchState(keyword, entries = CatalogRepository.search(keyword)))
            }
            failed?.let { emit(SearchState(keyword, mode, failure = it)) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchState())

    private suspend fun searchFullText(keyword: String): Flow<SearchState> =
        if (!CatalogRepository.hasDetailSearch()) flowOf(SearchState(keyword, SearchMode.BODY, missingDetail = true))
        else CatalogRepository.searchDetail(keyword).map { SearchState(keyword, SearchMode.BODY, it.entries, it.progress) }

    fun setQuery(text: String) {
        mutableQuery.value = text
    }

    fun setMode(mode: SearchMode) {
        mutableMode.value = mode
    }

    fun ask(question: String = query.value) {
        val text = question.trim()
        val config = AiSettings.state.value
        if (text.isEmpty() || !config.ready) return
        mutableQuery.value = text
        asking?.cancel()
        mutableSmart.value = SmartState(text, SmartResult(SmartStage.PLANNING))
        asking = launchGuarded({ mutableSmart.value = SmartState(text, failure = "搜索时出错：${it.message ?: it.javaClass.simpleName}") }) {
            try {
                val result = smart.search(config, text) { progress -> mutableSmart.value = SmartState(text, progress) }
                mutableSmart.value = SmartState(text, result)
            } catch (failure: AiException) {
                mutableSmart.value = SmartState(text, failure = failure.message)
            }
        }
    }

    fun stop() {
        asking?.cancel()
        mutableSmart.value = SmartState()
    }
}

@Composable
fun SearchScreen(initial: String) {
    val model = viewModel { SearchViewModel(initial) }
    val query by model.query.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val mode by model.mode.collectAsStateWithLifecycle()
    val smart by model.smartState.collectAsStateWithLifecycle()
    val ai by AiSettings.state.collectAsStateWithLifecycle()
    SearchContent(query, state, mode, smart, ai.ready, model::setQuery, model::setMode, { model.ask(it) }, model::stop)
}

@Composable
internal fun SearchContent(
    query: String,
    state: SearchState,
    mode: SearchMode,
    smart: SmartState,
    aiReady: Boolean,
    onQuery: (String) -> Unit,
    onMode: (SearchMode) -> Unit,
    onAsk: (String) -> Unit,
    onStop: () -> Unit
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
    val smartList = rememberLazyListState()
    val items = remember(state.entries) { state.entries.map { it.toDocItem() } }
    val picks = remember(smart.result?.hits) { smart.result?.hits.orEmpty().map { it.entry.toDocItem().copy(snippet = it.reason) } }
    Scaffold(
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton(navigator::back)
                    SearchField(query, onQuery, mode.hint, focusRequester = focus) { if (mode == SearchMode.SMART) onAsk(query) }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    SearchMode.entries.forEach { choice ->
                        FilterChip(mode == choice, { onMode(choice) }, { Text(choice.label) }, leadingIcon = if (choice != SearchMode.SMART) null else {
                            { Icon(Icons.Outlined.AutoAwesome, contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) }
                        })
                    }
                    val status = when {
                        mode == SearchMode.SMART -> smart.result?.let { if (it.stage == SmartStage.DONE) "${picks.size} 篇" else it.stage.label }
                        state.keyword.isEmpty() || state.missingDetail -> null
                        state.progress < 1f -> "已找到 ${items.size} 篇，搜索中"
                        // 找够就停，不再往后扫
                        state.mode == SearchMode.BODY && items.size >= CatalogRepository.DETAIL_RESULT_LIMIT -> "前 ${items.size} 篇"
                        else -> "${items.size} 篇"
                    }
                    if (status != null) Text(
                        status, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1
                    )
                    if (mode == SearchMode.SMART && smart.running) TextButton(onClick = onStop) { Text("停止") }
                }
                if (mode == SearchMode.SMART && smart.running) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (state.progress < 1f) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth(), drawStopIndicator = {})
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding()) {
                val bottom = padding.calculateBottomPadding() + 24.dp
                when {
                    mode == SearchMode.SMART -> SmartContent(query, smart, aiReady, onAsk) { DocList(picks, marks, smartList, bottom = bottom) }
                    state.missingDetail -> MessageState(
                        "还没有离线正文", message = "搜索正文需要先把正文下载到本地", action = "去下载",
                        onAction = { navigator.push(Route.Data) }
                    )
                    state.failure != null -> MessageState("搜索没有完成", message = "读取本地数据时出错：${state.failure}")
                    query.isBlank() -> MessageState(
                        "搜索全部文档", message = "输入编号会直接列出对应文档。切换到“正文”可以在已下载的全文里查找，记不清标题时用“智能”描述内容。",
                        icon = Icons.Outlined.Search
                    )
                    items.isEmpty() && (state.progress < 1f || state.keyword != query.trim()) -> SkeletonRows(6)
                    items.isEmpty() -> MessageState("没有找到“${state.keyword}”",
                        message = if (state.mode == SearchMode.BODY) null else "可以换个写法，或者切换到“正文”“智能”搜索")
                    else -> DocList(items, marks, list, bottom = bottom, highlight = state.keyword)
                }
            }
        }
    }
}

private val examples = listOf("看过就会忘掉它的怪物", "关于亲情、结局悲伤的中分故事", "写成实验记录的搞笑文章")

@Composable
private fun SmartContent(query: String, state: SmartState, ready: Boolean, onAsk: (String) -> Unit, results: @Composable () -> Unit) {
    val navigator = LocalNavigator.current
    val result = state.result
    when {
        !ready -> MessageState(
            "还没有设置 AI", message = "填写 Anthropic、OpenAI 或 Gemini 的 API 密钥并选好模型后，可以用一句话描述想找的文章。",
            icon = Icons.Outlined.AutoAwesome, action = "去设置", onAction = { navigator.push(Route.AiSettings) }
        )
        state.failure != null -> MessageState(
            "搜索没有完成", message = state.failure, icon = Icons.Outlined.CloudOff, action = "重试", onAction = { onAsk(state.question) },
            secondAction = "AI 设置", onSecondAction = { navigator.push(Route.AiSettings) }
        )
        result == null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MessageState(
                "描述想找的文章", message = "说说内容、气氛或印象里的片段，写完按搜索键。结果都来自本地目录。", icon = Icons.Outlined.AutoAwesome,
                action = "开始搜索".takeIf { query.isNotBlank() }, onAction = { onAsk(query) }
            )
            if (query.isBlank()) examples.forEach { example -> SuggestionChip(onClick = { onAsk(example) }, label = { Text(example) }) }
        }
        else -> {
            PlanRow(result)
            when {
                result.hits.isNotEmpty() -> results()
                state.running -> SkeletonRows(6)
                else -> MessageState(
                    "没有找到符合的文章", message = if (result.candidates == 0) "目录里没有对得上的条件，可以换个说法" else "看了 ${result.candidates} 篇候选，都不太符合，可以换个说法"
                )
            }
        }
    }
}

/** AI 把描述理解成了哪些条件；标签可以点开看全部。 */
@Composable
private fun PlanRow(result: SmartResult) {
    val navigator = LocalNavigator.current
    val plan = result.plan
    if (plan.isEmpty) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        plan.tags.forEach { tag -> SuggestionChip(onClick = { navigator.push(Route.TagDocs(tag)) }, label = { Text("#$tag") }) }
        if (plan.words.isNotEmpty()) {
            Text(plan.words.joinToString("、"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
