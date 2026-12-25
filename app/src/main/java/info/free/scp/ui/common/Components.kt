package info.free.scp.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.ObjectClass
import info.free.scp.ui.theme.MonoStyle
import info.free.scp.ui.theme.color

/** 单栏页面的内容宽度上限，平板上不会把一行拉满整屏。 */
val ContentMaxWidth = 840.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScpTopBar(
    title: String,
    onBack: (() -> Unit)?,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    subtitle: String? = null,
    fullWidth: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {}
) {
    // 和下面居中的内容左右对齐
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        TopAppBar(
            modifier = if (fullWidth) Modifier else Modifier.widthIn(max = ContentMaxWidth),
            title = {
                Column {
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            },
            navigationIcon = { if (onBack != null) BackButton(onBack) },
            actions = actions,
            scrollBehavior = scrollBehavior,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                scrolledContainerColor = MaterialTheme.colorScheme.background
            )
        )
    }
}

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回") }
}

/** 标题开头的编号，如 `SCP-CN-3017`；没有时为 null。 */
private val numberPrefix = Regex("^SCP-[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*", RegexOption.IGNORE_CASE)

internal fun splitTitle(title: String): Pair<String?, String> {
    val number = numberPrefix.find(title)?.value ?: return null to title
    val rest = title.drop(number.length).trim().trimStart('-', '–', '—', '－', ':', '：').trim()
    return number to rest
}

@Composable
fun ClassBadge(objectClass: ObjectClass, modifier: Modifier = Modifier) {
    Text(
        objectClass.label.uppercase(),
        modifier = modifier
            .background(objectClass.color(), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
        color = Color.White,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.5.sp
    )
}

/** 列表里一篇文档要显示的全部内容；由各页面从目录、历史、联网列表转换而来。 */
@Immutable
data class DocItem(
    val link: String,
    val title: String,
    val objectClass: ObjectClass? = null,
    val rating: Int? = null,
    val meta: String? = null,
    val snippet: String? = null
)

fun CatalogEntry.toDocItem(meta: String? = null) = DocItem(
    link = link,
    title = title,
    objectClass = ObjectClass.of(objectClass),
    rating = rating,
    meta = meta ?: listOfNotNull(
        author?.takeIf { it.isNotBlank() }, createdAt?.toLocalDate()?.toString()
    ).joinToString(" · ").ifEmpty { null },
    snippet = cleanSnippet(snippet)
)

/**
 * 目录摘要是正文开头的纯文字，常以评分模块、著作信息、编号和等级开场。
 * 有“描述”就从描述开始，其次从收容措施开始；整段是样式代码的不显示。
 */
internal fun cleanSnippet(snippet: String?): String? {
    if (snippet == null || styleCode.containsMatchIn(snippet)) return null
    val text = snippet.replace(ratingNoise, "").replace(whitespace, " ").trim()
    val body = snippetStarts.firstNotNullOfOrNull { start ->
        start.find(text)?.let { text.substring(it.range.last + 1).trim() }?.takeIf { it.length >= 16 }
    } ?: text
    return body.takeIf { it.length >= 8 }
}

private val styleCode = Regex("^\\s*\\+ 代码 - 代码|/ \\* .*CSS|@import")
private val snippetStarts = listOf(Regex("描述\\s*[:：]"), Regex("特殊收容措施\\s*[:：]"))

private val ratingNoise = Regex("评分\\s*[:：]\\s*[+\\-–]?\\d+(\\s*\\+\\s*[–\\-]\\s*x)?|^\\s*(关闭|著作信息|更多信息|X)\\s*|(关闭\\s*)?著作信息")
private val whitespace = Regex("\\s+")

@Immutable
data class DocMarks(val read: Boolean = false, val liked: Boolean = false, val later: Boolean = false)

/** 全应用统一的文档行：编号等宽、标题、等级、评分，右侧是待读/收藏/已读标记。 */
@Composable
fun DocRow(
    item: DocItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    marks: DocMarks = DocMarks(),
    selected: Boolean = false,
    highlight: String? = null,
    snippetLines: Int = 2,
    onLongClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val (number, name) = remember(item.title) { splitTitle(item.title) }
    // 只有评分、没有作者日期时放到编号那一行，不单独占一行
    val ratingOnTop = item.meta == null && (number != null || item.objectClass != null)
    val faded = if (marks.read && !selected) 0.62f else 1f
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
            .combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            if (number != null || item.objectClass != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (number != null) {
                        Text(
                            highlighted(number, highlight),
                            style = MonoStyle,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = scheme.primary.copy(alpha = faded),
                            maxLines = 1
                        )
                    }
                    item.objectClass?.let { ClassBadge(it) }
                    if (ratingOnTop) {
                        Spacer(Modifier.weight(1f))
                        item.rating?.let { RatingText(it) }
                    }
                }
            }
            Text(
                highlighted(name.ifEmpty { number.orEmpty() }, highlight),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = scheme.onSurface.copy(alpha = faded),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (item.snippet != null) {
                Text(
                    highlighted(item.snippet, highlight),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = snippetLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (item.meta != null || (item.rating != null && !ratingOnTop)) {
                Row(
                    Modifier.padding(top = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item.rating?.let { RatingText(it) }
                    item.meta?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        if (marks.later) MarkIcon(Icons.Outlined.Schedule, "待读", scheme.onSurfaceVariant)
        if (marks.liked) MarkIcon(Icons.Outlined.Bookmark, "已收藏", scheme.primary)
        if (marks.read) MarkIcon(Icons.Outlined.Check, "已读", scheme.primary)
        trailing?.invoke()
    }
}

@Composable
private fun MarkIcon(icon: ImageVector, label: String, tint: Color) {
    Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.padding(start = 8.dp).size(18.dp))
}

@Composable
fun RatingText(rating: Int, modifier: Modifier = Modifier) {
    Text(
        if (rating > 0) "+$rating" else rating.toString(),
        modifier = modifier,
        style = MonoStyle,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = if (rating >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    )
}

@Composable
private fun highlighted(text: String, keyword: String?): AnnotatedString {
    val color = MaterialTheme.colorScheme.primaryContainer
    val onColor = MaterialTheme.colorScheme.onPrimaryContainer
    return remember(text, keyword, color) {
        if (keyword.isNullOrBlank()) return@remember AnnotatedString(text)
        buildAnnotatedString {
            var from = 0
            while (true) {
                val at = text.indexOf(keyword, from, ignoreCase = true)
                if (at < 0) break
                append(text, from, at)
                withStyle(SpanStyle(background = color, color = onColor)) { append(text, at, at + keyword.length) }
                from = at + keyword.length
            }
            append(text, from, text.length)
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    inset: Dp = 16.dp,
    trailing: String? = null,
    action: String? = null,
    onAction: () -> Unit = {}
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = inset, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).semantics { heading() }
        )
        if (trailing != null) {
            Text(
                trailing,
                style = MonoStyle,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp)
            )
        }
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
fun OutlinedPanel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content
    )
}

@Composable
fun MessageState(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: ImageVector? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    secondAction: String? = null,
    onSecondAction: () -> Unit = {}
) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
    ) {
        if (icon != null) {
            Box(
                Modifier.size(56.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
                contentAlignment = Alignment.Center
            ) { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (message != null) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 360.dp)
            )
        }
        if (action != null) FilledTonalButton(onClick = onAction) { Text(action) }
        if (secondAction != null) TextButton(onClick = onSecondAction) { Text(secondAction) }
    }
}

@Composable
fun NetworkError(onRetry: () -> Unit, modifier: Modifier = Modifier, message: String = "请检查网络后重试") =
    MessageState("加载失败", modifier, message, Icons.Outlined.CloudOff, "重试", onRetry)

/** 加载时的占位行，尺寸和 [DocRow] 接近，内容到达时不跳动。 */
@Composable
fun SkeletonRows(count: Int, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier) {
        repeat(count) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Spacer(Modifier.size(84.dp, 12.dp).background(color, CircleShape))
                Spacer(Modifier.height(8.dp))
                Spacer(Modifier.fillMaxWidth(if (it % 2 == 0) 0.7f else 0.5f).height(16.dp).background(color, CircleShape))
            }
        }
    }
}

@Composable
fun FullScreen(padding: PaddingValues, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { content() }
}

@Composable
fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onSearch: () -> Unit = {}
) {
    val focus = LocalFocusManager.current
    Surface(
        modifier = modifier.fillMaxWidth().height(48.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Search,
                contentDescription = null,
                modifier = Modifier.padding(start = 16.dp, end = 10.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f)
                    .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    focus.clearFocus()
                    onSearch()
                }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                hint,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        inner()
                    }
                }
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Outlined.Close, contentDescription = "清除") }
            }
        }
    }
}
