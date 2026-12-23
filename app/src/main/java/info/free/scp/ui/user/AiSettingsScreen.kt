package info.free.scp.ui.user

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import info.free.scp.data.ai.AiPrompt
import info.free.scp.data.ai.AiProvider
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.Effort
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.GroupLabel
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.ScpInputDialog
import info.free.scp.ui.common.SwitchRow
import info.free.scp.ui.reader.ChoiceRow
import info.free.scp.ui.reader.analysisStore
import kotlinx.coroutines.launch

private enum class AiDialog { KEY, HOST, MODEL, MODEL_NAME, CLEAR }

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
    var test by remember(config.provider, config.current) { mutableStateOf<TestState>(TestState.Idle) }
    val access = config.current

    fun save(change: AiAccess.() -> AiAccess) {
        dialog = null
        if (!AiSettings.setAccess(config.provider, access.change())) scope.launch { snackbar.showSnackbar("系统密钥库不可用，密钥没有保存") }
    }

    ListScreen("AI 功能") {
        item {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GroupLabel("服务")
                GroupCard {
                    ChoiceRow(AiProvider.entries.map { it to it.label }, config.provider) { AiSettings.update { copy(provider = it) } }
                    EntryRow(null, "API 密钥", keyLabel(access.key)) { dialog = AiDialog.KEY }
                    RowDivider()
                    EntryRow(null, "模型", access.model) { dialog = AiDialog.MODEL }
                    RowDivider()
                    EntryRow(null, "接口地址", access.host) { dialog = AiDialog.HOST }
                    RowDivider()
                    TestRow(test, config.ready) {
                        test = TestState.Running
                        scope.launch { test = tryOut(client, config) }
                    }
                }
                Note("密钥加密保存在本机，不会进入备份。使用兼容 ${config.provider.label} 协议的其他服务时，改接口地址和模型即可。")

                GroupLabel("思考强度")
                GroupCard {
                    Choice("文章分析", "越高越细致，也更慢、更费额度") {
                        ChoiceRow(Effort.entries.map { it to it.label }, config.analysisEffort) { AiSettings.update { copy(analysisEffort = it) } }
                    }
                    RowDivider()
                    Choice("智能搜索", "一般用“低”就够") {
                        ChoiceRow(Effort.entries.map { it to it.label }, config.searchEffort) { AiSettings.update { copy(searchEffort = it) } }
                    }
                }

                GroupLabel("文章分析")
                GroupCard {
                    SwitchRow("第二次核对", "引文在本机比对之后，再请模型逐条检查引文能不能支持结论", config.recheck) { AiSettings.update { copy(recheck = it) } }
                    RowDivider()
                    Choice("默认附上的相关文章", "正文里链接或提到的文章，按次数从多到少") {
                        ChoiceRow(AiSettings.LINKED_DOCS.map { it to if (it == 0) "不附" else "$it 篇" }, config.linkedDocs) {
                            AiSettings.update { copy(linkedDocs = it) }
                        }
                    }
                    RowDivider()
                    EntryRow(null, "清除分析记录", if (records == 0) "没有保存的记录" else "$records 篇文章有记录") { if (records > 0) dialog = AiDialog.CLEAR }
                }
                Note("只有点了分析、发送或智能搜索才会联网请求。分析会发送文章正文，搜索会发送你的描述和目录里的候选条目，费用由服务商向你的账户收取。")
            }
        }
    }
    when (dialog) {
        AiDialog.KEY -> ScpInputDialog(
            "${config.provider.label} 密钥", "API 密钥", access.key, "保存", "取消", secret = true,
            onConfirm = { save { copy(key = it) } }, onDismiss = { dialog = null }
        )
        AiDialog.HOST -> ScpInputDialog(
            "接口地址", "留空恢复默认", access.host, "保存", "取消",
            onConfirm = { save { copy(host = it) } }, onDismiss = { dialog = null }
        )
        AiDialog.MODEL -> ModelSheet(client, config, onManual = { dialog = AiDialog.MODEL_NAME }, onDismiss = { dialog = null }) { save { copy(model = it) } }
        AiDialog.MODEL_NAME -> ScpInputDialog(
            "模型", "模型名称", access.model, "保存", "取消", allowBlank = false,
            onConfirm = { save { copy(model = it) } }, onDismiss = { dialog = null }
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

/** 先列出常用模型，填了密钥时再向服务商要完整列表。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(client: AiClient, config: AiConfig, onManual: () -> Unit, onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    val official = config.current.host == config.provider.host
    var fetched by remember { mutableStateOf<List<String>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (config.ready) try {
            fetched = client.models(config)
        } catch (error: AiException) {
            failure = error.message
        } else fetched = emptyList()
    }
    val models = (listOf(config.current.model) + (if (official) config.provider.models else emptyList()) + fetched.orEmpty()).distinct()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("选择模型", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onManual) { Text("手动输入") }
        }
        if (fetched == null && failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        failure?.let {
            Text("没能取到完整列表：$it", Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        LazyColumn(Modifier.navigationBarsPadding()) {
            items(models) { model ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(model) }.heightIn(min = 52.dp).padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(model, Modifier.weight(1f))
                    if (model == config.current.model) Icon(Icons.Outlined.Check, contentDescription = "当前", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
