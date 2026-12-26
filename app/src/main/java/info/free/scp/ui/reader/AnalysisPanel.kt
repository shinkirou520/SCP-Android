package info.free.scp.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.Analysis
import info.free.scp.data.ai.AnalysisArticle
import info.free.scp.data.ai.AnalysisTask
import info.free.scp.data.ai.Citation
import info.free.scp.data.ai.Claim
import info.free.scp.data.ai.ClaimKind
import info.free.scp.data.ai.Picked
import info.free.scp.data.ai.Reach
import info.free.scp.data.ai.Section
import info.free.scp.ui.common.GroupCard
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.OutlinedPanel
import info.free.scp.ui.common.RowDivider
import info.free.scp.ui.common.ScpDropdownMenu
import info.free.scp.ui.common.ScpMenuItem
import info.free.scp.ui.theme.MonoStyle
import info.free.scp.ui.user.EntryRow
import info.free.scp.util.copyText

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
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("AI 解读", style = MaterialTheme.typography.titleLarge)
                if (ready) Text(service, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = actions.onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "AI 设置") }
            if (onClose != null) IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "关闭解读") }
        }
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
            if (empty) item(key = "tasks") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GroupCard {
                        AnalysisTask.entries.forEachIndexed { index, task ->
                            if (index > 0) RowDivider()
                            EntryRow(null, task.label, task.hint) { onAsk(task.toRequest()) }
                        }
                    }
                    Text(
                        "每条结论都要附上原文，并在本机和原文逐字比对；对不上的不会显示为结论。本文和 AI 挑选的相关文章会发送给你设置的服务商，第二次核对会把结论和引文发送给你选的核对模型。",
                        Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant
                    )
                }
            }
            itemsIndexed(state.items, key = { index, _ -> keys[index] }) { _, it -> AnalysisCard(it, actions, { onRemove(it) }, { onAsk(requestOf(it.question)) }) }
            state.running?.let { running ->
                item(key = "running") {
                    OutlinedPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(running.label, style = MaterialTheme.typography.titleMedium)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Text(
                                    running.progress.stage.label + if (running.progress.read > 0) "，已读 ${running.progress.read} 篇相关文章" else "",
                                    style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                            Sections(running.progress.sections, actions.onCitation)
                        }
                    }
                }
            }
            state.failure?.let { failure ->
                item(key = "failure") {
                    OutlinedPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
                            Text(failure.request.label, style = MaterialTheme.typography.titleMedium)
                            Text(failure.message, Modifier.padding(top = 6.dp, end = 8.dp), color = scheme.error, style = MaterialTheme.typography.bodyMedium)
                            Row(Modifier.align(Alignment.End)) {
                                TextButton(onClick = actions.onSettings) { Text("AI 设置") }
                                TextButton(onClick = { onAsk(failure.request) }) { Text("重试") }
                            }
                        }
                    }
                }
            }
        }
        if (!empty) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnalysisTask.entries.forEach { task ->
                AssistChip(onClick = { onAsk(task.toRequest()) }, label = { Text(task.label) }, enabled = state.running == null && ready)
            }
        }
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

/** 这次会用到哪些资料。相关文章由模型挑选，用户只决定分析多深。 */
@Composable
private fun Sources(state: AnalysisUiState, reach: Reach, onReach: (Reach) -> Unit) {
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
private fun Expander(open: Boolean) = Icon(
    if (open) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
    contentDescription = if (open) "收起" else "展开", tint = MaterialTheme.colorScheme.onSurfaceVariant
)

internal fun lengthLabel(length: Int): String = if (length < 10_000) "$length 字" else "%.1f 万字".format(length / 10_000f)

@Composable
private fun AnalysisCard(item: Analysis, actions: AnalysisActions, onRemove: () -> Unit, onAgain: () -> Unit) {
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

@Composable
private fun Sections(sections: List<Section>, onCitation: (Citation) -> Unit) {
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
private fun QuestionBar(question: MutableState<String>, running: Boolean, ready: Boolean, onStop: () -> Unit, onAsk: (String) -> Unit) {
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
