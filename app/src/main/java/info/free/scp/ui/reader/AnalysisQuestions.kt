package info.free.scp.ui.reader

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import info.free.scp.data.ai.AnalysisTask
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.user.EntryRow

/* 提出问题：现成的题目和输入框。 */

/** 还没有任何结果时，逐项列出题目和说明。 */
@Composable
internal fun TaskList(onAsk: (AnalysisRequest) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GroupCard {
            AnalysisTask.entries.forEachIndexed { index, task ->
                if (index > 0) RowDivider()
                EntryRow(null, task.label, task.hint) { onAsk(task.toRequest()) }
            }
        }
        Text(
            "每条结论都要附上原文，并在本机和原文逐字比对；对不上的不会显示为结论。本文和 AI 挑选的相关文章会发送给你设置的服务商，第二次核对会把结论和引文发送给你选的核对模型。",
            Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 已经有结果后，题目收成输入框上面的一排。 */
@Composable
internal fun TaskChips(enabled: Boolean, onAsk: (AnalysisRequest) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AnalysisTask.entries.forEach { task -> AssistChip(onClick = { onAsk(task.toRequest()) }, label = { Text(task.label) }, enabled = enabled) }
    }
}

@Composable
internal fun QuestionBar(question: MutableState<String>, running: Boolean, ready: Boolean, onStop: () -> Unit, onAsk: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var draft by question
    val canSend = draft.isNotBlank() && ready && !running
    val onSend = {
        onAsk(draft)
        draft = ""
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(Modifier.weight(1f), shape = RoundedCornerShape(24.dp), color = scheme.surfaceContainerHigh) {
            BasicTextField(
                draft, { draft = it }, Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 18.dp, vertical = 12.dp), maxLines = 4,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface), cursorBrush = SolidColor(scheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                decorationBox = { inner ->
                    Box {
                        if (draft.isEmpty()) Text("就这篇文章提问", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                        inner()
                    }
                }
            )
        }
        if (running) FilledIconButton(onStop, Modifier.size(48.dp)) { Icon(Icons.Outlined.Stop, contentDescription = "停止") }
        else FilledIconButton(onSend, Modifier.size(48.dp), enabled = canSend) { Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "发送") }
    }
}
