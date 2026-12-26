package info.free.scp.ui.user

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import info.free.scp.data.ai.AiClient
import info.free.scp.data.ai.AiConfig
import info.free.scp.data.ai.AiException
import info.free.scp.data.ai.AiPrompt
import info.free.scp.data.ai.Effort
import info.free.scp.data.ai.ModelInfo

/* 向服务商发请求确认：密钥能不能用，模型支持哪些思考强度。 */

internal sealed interface QueryState {
    data object Idle : QueryState
    data object Running : QueryState
    data class Failed(val message: String) : QueryState
}

internal suspend fun AiClient.look(config: AiConfig, learn: (ModelInfo) -> Unit): QueryState = try {
    learn(inspect(config))
    QueryState.Idle
} catch (failure: AiException) {
    QueryState.Failed(failure.message.orEmpty())
}

internal sealed interface TestState {
    data object Idle : TestState
    data object Running : TestState
    data class Done(val message: String, val ok: Boolean) : TestState
}

internal suspend fun tryOut(client: AiClient, config: AiConfig): TestState = try {
    val started = System.nanoTime()
    client.complete(config, Effort.LOW, AiPrompt("只按要求回答。", "这是一次连接测试。", "请只回复两个字：正常"))
    TestState.Done("连接正常，用时 %.1f 秒".format((System.nanoTime() - started) / 1e9), true)
} catch (failure: AiException) {
    TestState.Done(failure.message.orEmpty(), false)
}

@Composable
internal fun TestRow(state: TestState, ready: Boolean, onTest: () -> Unit) {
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
