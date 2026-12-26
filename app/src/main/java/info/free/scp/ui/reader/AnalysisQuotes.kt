package info.free.scp.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import info.free.scp.data.ai.Citation
import info.free.scp.data.ai.Claim
import info.free.scp.data.ai.ClaimKind
import info.free.scp.data.ai.Section
import info.free.scp.ui.theme.MonoStyle

/* 结论和它依据的原文。 */

@Composable
internal fun Sections(sections: List<Section>, onCitation: (Citation) -> Unit) {
    sections.forEach { section ->
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (section.title.isNotEmpty()) {
                Text(section.title, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            section.claims.forEach { ClaimRow(it, onCitation) }
        }
    }
}

/** 一条结论。点开看它依据的原文。 */
@Composable
private fun ClaimRow(claim: Claim, onCitation: (Citation) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var open by rememberSaveable(claim.text) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
            .clickable(enabled = claim.citations.isNotEmpty(), role = Role.Button, onClickLabel = if (open) "收起原文" else "查看原文") { open = !open }
            .padding(vertical = 6.dp)
    ) {
        Text(
            buildAnnotatedString {
                if (claim.kind == ClaimKind.GUESS) {
                    withStyle(SpanStyle(color = scheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)) { append("推测　") }
                }
                append(claim.text)
            },
            style = MaterialTheme.typography.bodyMedium, fontSize = 15.sp, lineHeight = 24.sp,
            color = if (claim.kind == ClaimKind.ABSENT) scheme.onSurfaceVariant else scheme.onSurface
        )
        if (claim.citations.isNotEmpty()) {
            Text(
                claim.citations.map(::sourceLabel).distinct().joinToString("　"), Modifier.padding(top = 2.dp),
                style = MonoStyle, fontSize = 12.sp, lineHeight = 18.sp, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (claim.unchecked) {
            Text("没有得到第二次核对的结果", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        if (claim.kind == ClaimKind.ABSENT) {
            Text("“没有提到”无法用引文核对，仅供参考", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                claim.citations.forEach { QuoteCard(it) { onCitation(it) } }
            }
        }
    }
}

private fun sourceLabel(citation: Citation): String =
    if (citation.main) "原文 ¶${citation.number}" else "${info.free.scp.ui.common.splitTitle(citation.title).first ?: citation.title.take(10)} ¶${citation.number}"

@Composable
private fun QuoteCard(citation: Citation, onOpen: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 12.dp, end = 6.dp)) {
            val (before, quote, after) = remember(citation) { excerpt(citation.paragraph, citation.quote) }
            Text(
                buildAnnotatedString {
                    append(before)
                    withStyle(SpanStyle(background = scheme.primaryContainer, color = scheme.onPrimaryContainer)) { append(quote) }
                    append(after)
                },
                Modifier.padding(end = 8.dp), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (citation.main) "本文第 ${citation.number} 段" else citation.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant
                )
                TextButton(onClick = onOpen) { Text(if (citation.main) "在文中查看" else "打开这篇") }
            }
        }
    }
}

/** 引文前后各留一点上下文。标点或空白不同而对不上时，整段显示、不高亮。 */
internal fun excerpt(paragraph: String, quote: String, around: Int = 60): Triple<String, String, String> {
    val at = paragraph.indexOf(quote)
    if (at < 0 || quote.isEmpty()) return Triple(if (paragraph.length > 240) paragraph.take(240) + "…" else paragraph, "", "")
    val from = (at - around).coerceAtLeast(0)
    val end = at + quote.length
    val to = (end + around).coerceAtMost(paragraph.length)
    return Triple(
        (if (from > 0) "…" else "") + paragraph.substring(from, at), quote, paragraph.substring(end, to) + if (to < paragraph.length) "…" else ""
    )
}
