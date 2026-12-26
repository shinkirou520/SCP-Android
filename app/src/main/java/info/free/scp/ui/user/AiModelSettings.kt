package info.free.scp.ui.user

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import info.free.scp.data.ai.AiClient
import info.free.scp.data.ai.AiConfig
import info.free.scp.data.ai.AiException
import info.free.scp.data.ai.AiProvider
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.Effort
import info.free.scp.data.ai.ModelInfo
import info.free.scp.data.ai.ThinkingStyle
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.reader.ChoiceRow

/* 选择模型和思考强度，包括第二次核对用的。 */

/** 向服务商查询这个密钥能用的模型。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelSheet(client: AiClient, config: AiConfig, onManual: () -> Unit, onDismiss: () -> Unit, onChoose: (ModelInfo) -> Unit,
    title: String = "选择模型", header: @Composable () -> Unit = {}
) {
    var models by remember(config.provider) { mutableStateOf<List<ModelInfo>?>(null) }
    var failure by remember(config.provider) { mutableStateOf<String?>(null) }
    var filter by remember(config.provider) { mutableStateOf("") }
    LaunchedEffect(config.provider) {
        try {
            models = client.models(config)
        } catch (error: AiException) {
            failure = error.message
        }
    }
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onManual) { Text("手动输入") }
        }
        header()
        val all = models
        if (all == null && failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        val problem = failure?.let { "没能取到模型列表：$it" } ?: "服务商没有返回可用的模型，可以手动输入名称".takeIf { all?.isEmpty() == true }
        if (problem != null) Text(
            problem, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall,
            color = if (failure != null) scheme.error else scheme.onSurfaceVariant
        )
        if (all.orEmpty().size > 12) OutlinedTextField(
            filter, { filter = it }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), singleLine = true, label = { Text("筛选 ${all?.size} 个模型") }
        )
        LazyColumn(Modifier.navigationBarsPadding().imePadding()) {
            items(all.orEmpty().filter { filter.trim() in it.id || it.name.contains(filter.trim(), ignoreCase = true) }, key = { it.id }) { model ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(model) }.heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(model.name)
                        val details = listOfNotNull(
                            model.id.takeIf { it != model.name }, "即将停用".takeIf { model.retiring },
                            model.levels.takeIf { it.isNotEmpty() }?.let { "思考 " + it.joinToString("、", transform = Effort::label) }
                        )
                        if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    if (model.id == config.current.model) Icon(Icons.Outlined.Check, contentDescription = "当前", tint = scheme.primary)
                }
            }
        }
    }
}

/** 核对用的模型可以来自任何一家填过密钥的服务商。 */
@Composable
internal fun CheckSheet(client: AiClient, config: AiConfig, onManual: (AiProvider) -> Unit, onDismiss: () -> Unit, onChoose: (AiProvider, ModelInfo) -> Unit) {
    val usable = AiProvider.entries.filter { config.access.getValue(it).key.isNotEmpty() }
    var provider by remember { mutableStateOf(config.check?.provider?.takeIf { it in usable } ?: usable.firstOrNull() ?: config.provider) }
    val shown = config.copy(provider = provider, access = config.access.mapValues { (each, access) ->
        access.copy(model = config.check?.takeIf { it.provider == each }?.model.orEmpty())
    })
    ModelSheet(client, shown, { onManual(provider) }, onDismiss, { onChoose(provider, it) }, "核对用的模型") {
        if (usable.size > 1) ChoiceRow(usable.map { it to it.label }, provider) { provider = it }
        else Text(
            "想用其他服务商的模型，先在“服务”里切换过去并填写密钥。", Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 档位来自查询结果，不同模型看到的不一样。 */
@Composable
internal fun EffortSettings(config: AiConfig, query: QueryState, onQuery: () -> Unit) {
    val info = config.current.info
    val levels = info?.levels.orEmpty()
    if (levels.isNotEmpty() && query == QueryState.Idle) {
        Choice("文章分析", "越高越细致，也更慢、更费额度") { LevelRow(levels, config.level(config.analysisEffort)) { AiSettings.update { copy(analysisEffort = it) } } }
        RowDivider()
        Choice("智能搜索", "一般用最低的就够") { LevelRow(levels, config.level(config.searchEffort)) { AiSettings.update { copy(searchEffort = it) } } }
        RowDivider()
    }
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("模型支持的档位")
            val (text, color) = when {
                config.current.model.isEmpty() -> "选好模型后查询" to scheme.onSurfaceVariant
                query is QueryState.Failed -> query.message to scheme.error
                query == QueryState.Running -> "正在查询" to scheme.onSurfaceVariant
                info?.style == null -> "还没有查询" to scheme.onSurfaceVariant
                info.style == ThinkingStyle.FIXED -> "这个模型不能调节思考强度" to scheme.onSurfaceVariant
                else -> levels.joinToString("、", transform = Effort::label) to scheme.onSurfaceVariant
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = color)
        }
        TextButton(onClick = onQuery, enabled = config.ready && query != QueryState.Running) { Text(if (info?.style == null) "查询" else "重新查询") }
    }
}

/** 第二次核对用哪个模型、想多久。 */
@Composable
internal fun CheckSettings(config: AiConfig, query: QueryState, onPick: () -> Unit) {
    val check = config.check
    RowDivider()
    EntryRow(
        null, "核对用的模型", when {
            check == null -> "还没有选择，选好后才会核对"
            config.checking() == null -> "${check.provider.label} 的密钥已经删除，请重新选择"
            query == QueryState.Running -> "${check.provider.label} · ${check.model}，正在查询思考强度"
            query is QueryState.Failed -> "${check.provider.label} · ${check.model}，没能查到思考强度：${query.message}"
            check.provider == config.provider && check.model == config.current.model -> "${check.provider.label} · ${check.model}，和分析用的是同一个"
            else -> "${check.provider.label} · ${check.model}"
        }, onPick
    )
    val checking = config.checking()
    val levels = check?.info?.levels.orEmpty()
    if (check != null && checking != null && levels.isNotEmpty()) {
        RowDivider()
        Choice("核对时的思考强度", "一般用最低的就够") {
            LevelRow(levels, checking.level(check.effort)) { AiSettings.update { copy(check = check.copy(effort = it)) } }
        }
    }
}

internal fun effortNote(info: ModelInfo?): String? = when (info?.style) {
    ThinkingStyle.UNCHECKED -> "这个服务对写错的档位也照收不误，没法确认档位是否生效。"
    ThinkingStyle.BUDGET -> "这个模型按思考用的 token 数调节，三档由应用换算。"
    else -> null
}

@Composable
private fun LevelRow(levels: List<String>, current: String?, onSelect: (String) -> Unit) {
    // 档位多了分段按钮放不下，换成可以折行的
    if (levels.size <= 5) ChoiceRow(levels.map { it to Effort.label(it) }, current.orEmpty(), onSelect)
    else FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        levels.forEach { level -> FilterChip(level == current, { onSelect(level) }, { Text(Effort.label(level)) }) }
    }
}

@Composable
internal fun Choice(title: String, summary: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(top = 12.dp)) {
        Text(title, Modifier.padding(horizontal = 16.dp))
        Text(summary, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
internal fun Note(text: String) = Text(
    text, Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
)
