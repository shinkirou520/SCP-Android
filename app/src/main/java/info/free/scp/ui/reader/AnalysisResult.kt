package info.free.scp.ui.reader

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import info.free.scp.data.ai.Analysis
import info.free.scp.data.ai.Claim
import info.free.scp.data.ai.ClaimKind
import info.free.scp.data.ai.Picked
import info.free.scp.ui.common.OutlinedPanel
import info.free.scp.ui.common.ScpDropdownMenu
import info.free.scp.ui.common.ScpMenuItem
import info.free.scp.ui.theme.MonoStyle
import info.free.scp.util.copyText

/* 一次分析的结果。 */

@Composable
internal fun AnalysisCard(item: Analysis, actions: AnalysisActions, onRemove: () -> Unit, onAgain: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(bottom = 12.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item.question, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                CardMenu(listOf(
                    Triple("复制全文", Icons.Outlined.ContentCopy) { context.copyText(item.plainText()) },
                    Triple("重新分析", Icons.Outlined.Refresh, onAgain),
                    Triple("删除", Icons.Outlined.DeleteOutline, onRemove)
                ))
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(checkSummary(item), style = MaterialTheme.typography.bodySmall, color = scheme.primary)
                if (item.pages > 1) Text("读了本文 ${item.pages} 页", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                if (item.sections.isEmpty()) Text("这次的结论都没有通过核对，可以重新分析，或调高思考强度。", style = MaterialTheme.typography.bodyMedium)
                Sections(item.sections, actions.onCitation)
                if (item.picked.isNotEmpty()) PickedDocs(item.picked, actions.onDocument)
                if (item.rejected.isNotEmpty()) Rejected(item.rejected)
                item.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
                HorizontalDivider(color = scheme.outlineVariant)
                Text(
                    item.model + item.checker?.let { " · 核对 $it" }.orEmpty() + " · 输入 ${tokenLabel(item.input)} · 输出 ${tokenLabel(item.output)}", style = MonoStyle, fontSize = 11.sp, lineHeight = 16.sp,
                    fontWeight = FontWeight.Normal, color = scheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CardMenu(items: List<Triple<String, ImageVector, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = "这次分析的操作", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ScpDropdownMenu(open, { open = false }) {
            items.forEach { (label, icon, action) ->
                ScpMenuItem(label, {
                    open = false
                    action()
                }, icon)
            }
        }
    }
}

internal fun checkSummary(item: Analysis): String {
    val quoted = item.claims.count { it.citations.isNotEmpty() }
    val unchecked = item.claims.count { it.unchecked }
    return when {
        quoted == 0 -> "没有可以引用的原文"
        item.rechecked -> "$quoted 条都找到了原文，并通过了第二次核对"
        unchecked > 0 -> "$quoted 条都找到了原文，其中 ${quoted - unchecked} 条通过了第二次核对，$unchecked 条没有得到核对结果"
        else -> "$quoted 条都找到了原文"
    }
}

private fun tokenLabel(count: Int): String = if (count < 10_000) "$count" else "%.1f 万".format(count / 10_000f)

/** 模型挑了哪几篇、为什么。 */
@Composable
private fun PickedDocs(docs: List<Picked>, onDocument: (Picked) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(color = scheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().animateContentSize()) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("AI 挑选了 ${docs.size} 篇相关文章", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                Expander(open)
            }
            if (open) docs.forEach { doc ->
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "打开") { onDocument(doc) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(doc.title, style = MaterialTheme.typography.bodyMedium)
                    Text(doc.reason, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Rejected(claims: List<Claim>) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(color = scheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().animateContentSize()) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${claims.size} 条没有通过核对，不要采信", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                Expander(open)
            }
            if (open) claims.forEach { claim ->
                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) {
                    Text(claim.text, Modifier.alpha(0.72f), style = MaterialTheme.typography.bodyMedium)
                    Text(claim.problem.orEmpty(), color = scheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun Expander(open: Boolean) = Icon(
    if (open) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
    contentDescription = if (open) "收起" else "展开", tint = MaterialTheme.colorScheme.onSurfaceVariant
)

internal fun Analysis.plainText(): String = buildString {
    append(question).append('\n')
    sections.forEach { section ->
        if (section.title.isNotEmpty()) append('\n').append(section.title).append('\n')
        section.claims.forEach { claim ->
            append("· ").append(if (claim.kind == ClaimKind.GUESS) "推测：" else "").append(claim.text).append('\n')
            claim.citations.forEach { append("  “").append(it.quote).append("”——《").append(it.title).append("》\n") }
        }
    }
    append("\n由 ").append(model).append(" 生成")
}
