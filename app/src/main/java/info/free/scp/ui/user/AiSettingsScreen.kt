package info.free.scp.ui.user

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.data.ai.AiAccess
import info.free.scp.data.ai.AiClient
import info.free.scp.data.ai.AiProvider
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.CheckModel
import info.free.scp.data.ai.Effort
import info.free.scp.data.ai.ModelInfo
import info.free.scp.data.ai.Reach
import info.free.scp.data.ai.cleanHost
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.GroupLabel
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.ScpInputDialog
import info.free.scp.ui.common.SwitchRow
import info.free.scp.ui.reader.ChoiceRow
import info.free.scp.ui.reader.analysisStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class AiDialog { KEY, HOST, MODEL, MODEL_NAME, CHECK, CHECK_NAME, CLEAR }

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
                GroupCard { LimitRows(config.limits) { limiting = it } }
                Note("默认都不限制，读多少由分析深度和模型一次能读的长度决定。到了上限会停止查找并在结果下面说明；正在读的这篇文章总会读，太长时只读开头。")
                Note("只有选择模型、查询、测试、分析、提问和智能搜索时才会联网请求。分析会发送文章正文，第二次核对会发送结论和引文，搜索会发送你的描述和目录里的候选条目，费用由服务商向你的账户收取。")
            }
        }
    }
    limiting?.let { LimitSheet(it, config.limits) { limiting = null } }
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

internal fun keyLabel(key: String): String = when {
    key.isEmpty() -> "还没有填写"
    key.length < 12 -> "已填写"
    else -> "已填写，末四位 ${key.takeLast(4)}"
}
