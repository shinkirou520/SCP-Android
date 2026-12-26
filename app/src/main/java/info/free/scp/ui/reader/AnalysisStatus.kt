package info.free.scp.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import info.free.scp.data.ai.Citation
import info.free.scp.data.ai.Reach
import info.free.scp.ui.common.OutlinedPanel

/* 解读面板里的状态：用的是哪个服务、有哪些资料、正在做什么、为什么没成功。 */

@Composable
internal fun AnalysisHeader(service: String?, onSettings: () -> Unit, onClose: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("AI 解读", style = MaterialTheme.typography.titleLarge)
            if (service != null) Text(
                service, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "AI 设置") }
        if (onClose != null) IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "关闭解读") }
    }
}

/** 这次会用到哪些资料。相关文章由模型挑选，用户只决定分析多深。 */
@Composable
internal fun Sources(state: AnalysisUiState, reach: Reach, onReach: (Reach) -> Unit) {
    val size = if (state.paged) "本文分成多页，会全部读入。这一页约 ${lengthLabel(state.length)}" else "本文约 ${lengthLabel(state.length)}"
    val scheme = MaterialTheme.colorScheme
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(top = 12.dp, bottom = 12.dp)) {
            Text("资料", Modifier.padding(horizontal = 16.dp))
            Text(
                when (state.related) {
                    null -> "正在整理"
                    0 -> "${size}，没有提到其他文章"
                    else -> "${size}，提到 ${state.related} 篇其他文章，由 AI 挑选要读的"
                },
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant
            )
            if (state.related != null) {
                ChoiceRow(Reach.entries.map { it to it.label }, reach, onReach)
                Text(reach.hint, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}

internal fun lengthLabel(length: Int): String = if (length < 10_000) "$length 字" else "%.1f 万字".format(length / 10_000f)

/** 正在进行的一次分析：做到哪一步，已经写出来的先显示。 */
@Composable
internal fun RunningCard(running: AnalysisUiState.Running, onCitation: (Citation) -> Unit) {
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(running.label, style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    running.progress.stage.label + if (running.progress.read > 0) "，已读 ${running.progress.read} 篇相关文章" else "",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Sections(running.progress.sections, onCitation)
        }
    }
}

@Composable
internal fun FailureCard(failure: AnalysisUiState.Failure, onSettings: () -> Unit, onAsk: (AnalysisRequest) -> Unit) {
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
            Text(failure.request.label, style = MaterialTheme.typography.titleMedium)
            Text(failure.message, Modifier.padding(top = 6.dp, end = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onSettings) { Text("AI 设置") }
                TextButton(onClick = { onAsk(failure.request) }) { Text("重试") }
            }
        }
    }
}
