package info.free.scp.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.Analysis
import info.free.scp.data.ai.AnalysisArticle
import info.free.scp.data.ai.AnalysisTask
import info.free.scp.data.ai.Citation
import info.free.scp.data.ai.Picked
import info.free.scp.data.ai.Reach
import info.free.scp.ui.common.MessageState

/** 面板要用到的、由阅读页提供的动作和跨开关保留的状态。 */
internal class AnalysisActions(
    val list: LazyListState,
    /** 输入框里的草稿；选中正文里的文字提问时会预先填好。只在输入框里读，打字时已有的结果不用重组。 */
    val draft: MutableState<String>,
    val onCitation: (Citation) -> Unit,
    val onDocument: (Picked) -> Unit,
    val onSettings: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnalysisSheet(model: AnalysisViewModel, article: AnalysisArticle, actions: AnalysisActions, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Box(Modifier.fillMaxHeight(0.94f)) { AnalysisPanel(model, article, actions, onClose = null) }
    }
}

@Composable
internal fun AnalysisPane(model: AnalysisViewModel, article: AnalysisArticle, actions: AnalysisActions, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().statusBarsPadding()) { AnalysisPanel(model, article, actions, onClose) }
}

@Composable
private fun AnalysisPanel(model: AnalysisViewModel, article: AnalysisArticle, actions: AnalysisActions, onClose: (() -> Unit)?) {
    val state by model.state.collectAsStateWithLifecycle()
    val config by AiSettings.state.collectAsStateWithLifecycle()
    LaunchedEffect(model, article) { model.prepare(article) }
    AnalysisContent(
        state, config.ready, "${config.provider.label} · ${config.current.model}", actions, onClose,
        onAsk = model::ask, onStop = model::stop, onRemove = model::remove,
        reach = config.reach, onReach = { AiSettings.update { copy(reach = it) } }
    )
}

@Composable
internal fun AnalysisContent(
    state: AnalysisUiState,
    ready: Boolean,
    service: String,
    actions: AnalysisActions,
    onClose: (() -> Unit)?,
    onAsk: (AnalysisRequest) -> Unit,
    onStop: () -> Unit,
    onRemove: (Analysis) -> Unit,
    reach: Reach,
    onReach: (Reach) -> Unit
) {
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        AnalysisHeader(service.takeIf { ready }, actions.onSettings, onClose)
        if (!ready && state.items.isEmpty()) {
            MessageState(
                "还没有设置 AI", message = "填写 Anthropic、OpenAI 或 Gemini 的 API 密钥并选好模型后，就能分析这篇文章。",
                icon = Icons.Outlined.AutoAwesome, action = "去设置", onAction = actions.onSettings
            )
            return@Column
        }
        val keys = remember(state.items) { cardKeys(state.items) }
        val empty = state.items.isEmpty() && state.running == null && state.failure == null
        // 新的一次分析从它的标题开始看，而不是跳到末尾
        LaunchedEffect(state.running?.label) { if (state.running != null) actions.list.animateScrollToItem(state.items.size + 1) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), actions.list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "sources") { Sources(state, reach, onReach) }
            if (empty) item(key = "tasks") { TaskList(onAsk) }
            itemsIndexed(state.items, key = { index, _ -> keys[index] }) { _, it -> AnalysisCard(it, actions, { onRemove(it) }, { onAsk(requestOf(it.question)) }) }
            state.running?.let { item(key = "running") { RunningCard(it, actions.onCitation) } }
            state.failure?.let { item(key = "failure") { FailureCard(it, actions.onSettings, onAsk) } }
        }
        if (!empty) TaskChips(enabled = state.running == null && ready, onAsk)
        QuestionBar(actions.draft, state.running != null, ready, onStop) { onAsk(questionRequest(it)) }
    }
}

/** 删掉前面一张时，后面几张的展开状态不串位。同一个问题可以问很多次，完全一样的再加序号。 */
internal fun cardKeys(items: List<Analysis>): List<String> {
    val seen = HashMap<String, Int>()
    return items.map { item ->
        val key = "${item.question}|${item.model}|${item.input}|${item.output}"
        "$key|${seen.merge(key, 1, Int::plus)}"
    }
}

private fun requestOf(label: String) = AnalysisTask.entries.firstOrNull { it.label == label }?.toRequest() ?: questionRequest(label)
