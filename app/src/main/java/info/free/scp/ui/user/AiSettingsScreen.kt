package info.free.scp.ui.user

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.data.ai.AiAccess
import info.free.scp.data.ai.AiClient
import info.free.scp.data.ai.AiConfig
import info.free.scp.data.ai.AiException
import info.free.scp.data.ai.AiLimits
import info.free.scp.data.ai.AiPrompt
import info.free.scp.data.ai.AiProvider
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.CheckModel
import info.free.scp.data.ai.Effort
import info.free.scp.data.ai.ModelInfo
import info.free.scp.data.ai.Reach
import info.free.scp.data.ai.ThinkingStyle
import info.free.scp.data.ai.cleanHost
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.GroupLabel
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.common.ScpActionSheet
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.ScpInputDialog
import info.free.scp.ui.common.SheetAction
import info.free.scp.ui.common.SwitchRow
import info.free.scp.ui.reader.ChoiceRow
import info.free.scp.ui.reader.analysisStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class AiDialog { KEY, HOST, MODEL, MODEL_NAME, CHECK, CHECK_NAME, CLEAR }

/** 用量上限里的一项。选项里没有的旧值照样显示。 */
private enum class Limit(
    val title: String, val summary: String, val choices: List<Int>, val label: (Int) -> String,
    val get: (AiLimits) -> Int?, val set: AiLimits.(Int?) -> AiLimits
) {
    ARTICLES("相关文章", "最多参考几篇", listOf(3, 5, 10, 20, 40), { "$it 篇" }, { it.articles }, { copy(articles = it) }),
    DEPTH("往下找几层", "深度分析时，从相关文章里继续找", listOf(1, 2, 3, 5), { "$it 层" }, { it.depth }, { copy(depth = it) }),
    REQUESTS("请求次数", "一次分析里向模型发几次请求，包括挑选、写作和核对", listOf(3, 5, 8, 12, 20), { "$it 次" }, { it.requests }, { copy(requests = it) }),
    TOKENS("token 总量", "输入和输出合计，按字数估算", listOf(30_000, 60_000, 120_000, 300_000, 600_000), { "${it / 10_000} 万" }, { it.tokens }, { copy(tokens = it) })
}

private sealed interface QueryState {
    data object Idle : QueryState
    data object Running : QueryState
    data class Failed(val message: String) : QueryState
}

private sealed interface TestState {
    data object Idle : TestState
    data object Running : TestState
    data class Done(val message: String, val ok: Boolean) : TestState
}

@Composable
fun AiSettingsScreen() {
    val config by AiSettings.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val client = remember { AiClient() }
    val store = remember { analysisStore() }
    var records by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { records = store.count() }
    var dialog by remember { mutableStateOf<AiDialog?>(null) }
    var manualProvider by remember { mutableStateOf(config.provider) }
    var test by remember(config.provider, config.current.copy(info = null)) { mutableStateOf<TestState>(TestState.Idle) }
    val access = config.current
    var query by remember(config.provider) { mutableStateOf<QueryState>(QueryState.Idle) }
    var querying by remember(config.provider) { mutableStateOf<Job?>(null) }
    var checkQuery by remember { mutableStateOf<QueryState>(QueryState.Idle) }
    var checking by remember { mutableStateOf<Job?>(null) }
    var limiting by remember { mutableStateOf<Limit?>(null) }

    fun save(next: AiAccess): Boolean {
        dialog = null
        return AiSettings.setAccess(config.provider, next).also { saved ->
            if (!saved) scope.launch { snackbar.showSnackbar("系统密钥库不可用，密钥没有保存") }
        }
    }

    /** 查出 [asked] 这个模型支持的思考强度并记下来。 */
    fun inspect(asked: AiAccess) {
        querying?.cancel()
        query = QueryState.Running
        querying = scope.launch {
            query = client.look(config.copy(access = config.access + (config.provider to asked))) { AiSettings.learn(config.provider, asked, it) }
        }
    }

    fun choose(model: ModelInfo) {
        val next = access.copy(model = model.id, info = model)
        if (save(next) && model.style == null) inspect(next) else query = QueryState.Idle
    }

    fun chooseCheck(provider: AiProvider, model: ModelInfo) {
        dialog = null
        val chosen = CheckModel(provider, model.id, model.takeIf { it.style != null }, config.check?.effort ?: Effort.LOW)
        AiSettings.update { copy(check = chosen) }
        checking?.cancel()
        checkQuery = QueryState.Idle
        if (chosen.info != null) return
        val asked = config.copy(check = chosen).checking() ?: return
        checkQuery = QueryState.Running
        checking = scope.launch { checkQuery = client.look(asked) { AiSettings.learnCheck(chosen, it) } }
    }

    ListScreen("AI 功能") {
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GroupLabel("服务")
                GroupCard {
                    ChoiceRow(AiProvider.entries.map { it to it.label }, config.provider) { AiSettings.update { copy(provider = it) } }
                    EntryRow(null, "API 密钥", keyLabel(access.key)) { dialog = AiDialog.KEY }
                    RowDivider()
                    EntryRow(null, "模型", access.model.ifEmpty { if (access.key.isEmpty()) "填写密钥后从服务商查询" else "还没有选择" }) {
                        dialog = if (access.key.isEmpty()) AiDialog.KEY else AiDialog.MODEL
                    }
                    RowDivider()
                    EntryRow(null, "接口地址", access.host) { dialog = AiDialog.HOST }
                    RowDivider()
                    TestRow(test, config.ready) {
                        test = TestState.Running
                        scope.launch { test = tryOut(client, config) }
                    }
                }
                Note(
                    "密钥加密保存在本机，不会进入备份。模型列表来自服务商；接口没有说明支持哪些思考强度时，选好模型后会逐档发一条极短的请求来确认，费用很少。" +
                        "使用兼容 ${config.provider.label} 协议的其他服务时，改接口地址即可。"
                )

                GroupLabel("思考强度")
                GroupCard { EffortSettings(config, query, onQuery = { inspect(access.copy(info = null)) }) }
                effortNote(access.info)?.let { Note(it) }

                GroupLabel("文章分析")
                GroupCard {
                    SwitchRow("第二次核对", "引文在本机比对之后，再请你选的模型逐条检查引文能不能支持结论", config.recheck) { AiSettings.update { copy(recheck = it) } }
                    if (config.recheck) CheckSettings(config, checkQuery) { dialog = AiDialog.CHECK }
                    RowDivider()
                    Choice("分析深度", config.reach.hint) {
                        ChoiceRow(Reach.entries.map { it to it.label }, config.reach) { AiSettings.update { copy(reach = it) } }
                    }
                    RowDivider()
                    EntryRow(null, "清除分析记录", if (records == 0) "没有保存的记录" else "$records 篇文章有记录") { if (records > 0) dialog = AiDialog.CLEAR }
                }
                GroupLabel("用量上限")
                GroupCard {
                    Limit.entries.forEachIndexed { index, limit ->
                        if (index > 0) RowDivider()
                        EntryRow(null, limit.title, "${limit.get(config.limits)?.let { "最多 ${limit.label(it)}" } ?: "不限制"} · ${limit.summary}") { limiting = limit }
                    }
                }
                Note("默认都不限制，读多少由分析深度和模型一次能读的长度决定。到了上限会停止查找并在结果下面说明；正在读的这篇文章总会读，太长时只读开头。")
                Note("只有选择模型、查询、测试、分析、提问和智能搜索时才会联网请求。分析会发送文章正文，第二次核对会发送结论和引文，搜索会发送你的描述和目录里的候选条目，费用由服务商向你的账户收取。")
            }
        }
    }
    limiting?.let { limit ->
        val chosen = limit.get(config.limits)
        ScpActionSheet("${limit.title}：${limit.summary}", (listOf<Int?>(null) + limit.choices).map { value ->
            SheetAction(
                value?.let(limit.label) ?: "不限制", { AiSettings.update { copy(limits = limit.set(limits, value)) } },
                if (value == chosen) Icons.Outlined.RadioButtonChecked else Icons.Outlined.RadioButtonUnchecked
            )
        }, onDismiss = { limiting = null })
    }
    when (dialog) {
        AiDialog.KEY -> ScpInputDialog(
            "${config.provider.label} 密钥", "API 密钥", access.key, "保存", "取消", secret = true,
            onConfirm = { key ->
                // 填好密钥接着就选模型
                if (save(access.copy(key = key)) && key.isNotBlank() && access.model.isEmpty()) dialog = AiDialog.MODEL
            }, onDismiss = { dialog = null }
        )
        AiDialog.HOST -> ScpInputDialog(
            "接口地址", "留空恢复默认", access.host, "保存", "取消",
            onConfirm = { host ->
                // 换了服务，原来的模型多半不存在
                val changed = cleanHost(config.provider, host) != access.host
                save(if (changed) access.copy(host = host, model = "", info = null) else access)
            }, onDismiss = { dialog = null }
        )
        AiDialog.MODEL -> ModelSheet(client, config, onManual = { dialog = AiDialog.MODEL_NAME }, onDismiss = { dialog = null }, onChoose = ::choose)
        AiDialog.MODEL_NAME -> ScpInputDialog(
            "模型", "模型名称", access.model, "保存", "取消", allowBlank = false,
            onConfirm = { name ->
                val next = access.copy(model = name.trim().removePrefix("models/"), info = null)
                if (save(next)) inspect(next)
            }, onDismiss = { dialog = null }
        )
        AiDialog.CHECK -> CheckSheet(client, config, onManual = {
            manualProvider = it
            dialog = AiDialog.CHECK_NAME
        }, onDismiss = { dialog = null }, onChoose = ::chooseCheck)
        AiDialog.CHECK_NAME -> ScpInputDialog(
            "核对用的模型", "${manualProvider.label} 的模型名称", config.check?.takeIf { it.provider == manualProvider }?.model.orEmpty(), "保存", "取消", allowBlank = false,
            onConfirm = { chooseCheck(manualProvider, ModelInfo(it.trim().removePrefix("models/"))) }, onDismiss = { dialog = null }
        )
        AiDialog.CLEAR -> ScpConfirmDialog(
            "清除分析记录", "会删除 $records 篇文章的全部 AI 分析，不影响文章和阅读记录。", "清除", "取消", destructive = true,
            onConfirm = {
                dialog = null
                scope.launch {
                    store.clear()
                    records = store.count()
                }
            }, onDismiss = { dialog = null }
        )
        null -> Unit
    }
}

private suspend fun AiClient.look(config: AiConfig, learn: (ModelInfo) -> Unit): QueryState = try {
    learn(inspect(config))
    QueryState.Idle
} catch (failure: AiException) {
    QueryState.Failed(failure.message.orEmpty())
}

internal fun keyLabel(key: String): String = when {
    key.isEmpty() -> "还没有填写"
    key.length < 12 -> "已填写"
    else -> "已填写，末四位 ${key.takeLast(4)}"
}

private suspend fun tryOut(client: AiClient, config: AiConfig): TestState = try {
    val started = System.nanoTime()
    client.complete(config, Effort.LOW, AiPrompt("只按要求回答。", "这是一次连接测试。", "请只回复两个字：正常"))
    TestState.Done("连接正常，用时 %.1f 秒".format((System.nanoTime() - started) / 1e9), true)
} catch (failure: AiException) {
    TestState.Done(failure.message.orEmpty(), false)
}

@Composable
private fun TestRow(state: TestState, ready: Boolean, onTest: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("测试连接")
            val (text, color) = when (state) {
                TestState.Idle -> "发一条很短的消息，看密钥和模型能不能用" to scheme.onSurfaceVariant
                TestState.Running -> "正在等待回复" to scheme.onSurfaceVariant
                is TestState.Done -> state.message to if (state.ok) scheme.primary else scheme.error
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = color)
        }
        TextButton(onClick = onTest, enabled = ready && state != TestState.Running) { Text("测试") }
    }
}

@Composable
private fun Choice(title: String, summary: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(top = 12.dp)) {
        Text(title, Modifier.padding(horizontal = 16.dp))
        Text(summary, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun Note(text: String) = Text(
    text, Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp),
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
)

private fun effortNote(info: ModelInfo?): String? = when (info?.style) {
    ThinkingStyle.UNCHECKED -> "这个服务对写错的档位也照收不误，没法确认档位是否生效。"
    ThinkingStyle.BUDGET -> "这个模型按思考用的 token 数调节，三档由应用换算。"
    else -> null
}

/** 档位来自查询结果，不同模型看到的不一样。 */
@Composable
private fun EffortSettings(config: AiConfig, query: QueryState, onQuery: () -> Unit) {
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

@Composable
private fun LevelRow(levels: List<String>, current: String?, onSelect: (String) -> Unit) {
    // 档位多了分段按钮放不下，换成可以折行的
    if (levels.size <= 5) ChoiceRow(levels.map { it to Effort.label(it) }, current.orEmpty(), onSelect)
    else FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        levels.forEach { level -> FilterChip(level == current, { onSelect(level) }, { Text(Effort.label(level)) }) }
    }
}

/** 第二次核对用哪个模型、想多久。 */
@Composable
private fun CheckSettings(config: AiConfig, query: QueryState, onPick: () -> Unit) {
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

/** 核对用的模型可以来自任何一家填过密钥的服务商。 */
@Composable
private fun CheckSheet(client: AiClient, config: AiConfig, onManual: (AiProvider) -> Unit, onDismiss: () -> Unit, onChoose: (AiProvider, ModelInfo) -> Unit) {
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

/** 向服务商查询这个密钥能用的模型。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(client: AiClient, config: AiConfig, onManual: () -> Unit, onDismiss: () -> Unit, onChoose: (ModelInfo) -> Unit,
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
