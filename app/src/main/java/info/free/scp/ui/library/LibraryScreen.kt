package info.free.scp.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.bean.ScpLikeBox
import info.free.scp.bean.ScpRecordModel
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.data.catalog.DocNumber
import info.free.scp.data.reading.ReadingListRepository.Companion.DEFAULT_BOX_ID
import info.free.scp.data.reading.ReadingPositions
import info.free.scp.data.reading.UserLibrary
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.DocItem
import info.free.scp.ui.common.DocMenu
import info.free.scp.ui.common.DocRow
import info.free.scp.ui.common.GroupLabel
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.ScpActionSheet
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.ScpInputDialog
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.common.SheetAction
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.rememberDocMenu
import info.free.scp.ui.common.rememberDocOpener
import info.free.scp.ui.common.rememberMarks
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import info.free.scp.ui.theme.MonoStyle
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class LibraryTab(val title: String) { LATER("待读"), LIKED("收藏"), HISTORY("历史") }

@Composable
fun LibraryScreen() {
    val pager = rememberPagerState { LibraryTab.entries.size }
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val tab = LibraryTab.entries[pager.currentPage]
    Scaffold(
        topBar = {
            Column {
                ScpTopBar("书架", null) {
                    when (tab) {
                        LibraryTab.LATER -> IconButton(onClick = { importing = true }) {
                            Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, contentDescription = "批量加入待读")
                        }
                        LibraryTab.LIKED -> IconButton(onClick = { naming = true }) {
                            Icon(Icons.Outlined.Add, contentDescription = "新建收藏夹")
                        }
                        LibraryTab.HISTORY -> IconButton(onClick = { clearing = true }) {
                            Icon(Icons.Outlined.DeleteSweep, contentDescription = "清空历史")
                        }
                    }
                }
                PrimaryTabRow(pager.currentPage, containerColor = MaterialTheme.colorScheme.background) {
                    LibraryTab.entries.forEachIndexed { index, item ->
                        Tab(index == pager.currentPage, { scope.launch { pager.animateScrollToPage(index) } }, text = { Text(item.title) })
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            val content = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp)
            HorizontalPager(pager, Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), beyondViewportPageCount = 1) { page ->
                when (LibraryTab.entries[page]) {
                    LibraryTab.LATER -> LaterList(content) { importing = true }
                    LibraryTab.LIKED -> BoxList(content)
                    LibraryTab.HISTORY -> HistoryList(content)
                }
            }
        }
    }
    if (importing) ImportDialog { importing = false }
    if (naming) {
        ScpInputDialog("新建收藏夹", "名称", "", "创建", "取消", allowBlank = false, onConfirm = {
            UserLibrary.createBox(it.trim())
            naming = false
        }, onDismiss = { naming = false })
    }
    if (clearing) {
        ScpConfirmDialog("清空历史", "会清除全部阅读历史，收藏、已读和待读不受影响。", "清空", "取消", onConfirm = {
            UserLibrary.clearHistory()
            clearing = false
        }, onDismiss = { clearing = false }, destructive = true)
    }
}

@Composable
private fun LaterList(padding: PaddingValues, onImport: () -> Unit) {
    val records by remember { UserLibrary.later() }.collectAsStateWithLifecycle(null)
    RecordList(records, padding, grouped = false, removeLabel = "移出待读",
        onRemove = { UserLibrary.setLater(it.link, it.title, false) }) {
        MessageState("待读列表是空的", message = "在文章页点时钟图标加入，也可以粘贴一串编号批量加入",
            icon = Icons.Outlined.Schedule, action = "批量加入", onAction = onImport)
    }
}

@Composable
private fun HistoryList(padding: PaddingValues) {
    val records by remember { UserLibrary.history() }.collectAsStateWithLifecycle(null)
    RecordList(records, padding, grouped = true, removeLabel = "删除这条记录", onRemove = { UserLibrary.removeFromHistory(it.link) }) {
        MessageState("还没有阅读历史", icon = Icons.Outlined.History)
    }
}

@Composable
internal fun RecordList(
    records: List<ScpRecordModel>?,
    padding: PaddingValues,
    grouped: Boolean,
    removeLabel: String,
    onRemove: (DocItem) -> Unit,
    empty: @Composable () -> Unit
) {
    if (records == null) return SkeletonRows(6)
    if (records.isEmpty()) return empty()
    val opener = rememberDocOpener()
    val marks = rememberMarks()
    val menu = rememberDocMenu()
    val positions = remember(records) { ReadingPositions.instance.all() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        itemsIndexed(records, key = { _, record -> record.link }) { index, record ->
            Column(Modifier.animateItem()) {
                // 历史可能有几千条，日期等露出来再算
                val previous = records.getOrNull(index - 1)?.viewTime
                val day = remember(record.viewTime) { dayLabel(record.viewTime.time) }
                val newDay = remember(record.viewTime, previous) { previous == null || dayLabel(previous.time) != day }
                if (grouped && newDay) GroupLabel(day)
                else if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                val item = remember(record, positions) {
                    DocItem(
                        record.link, record.title,
                        meta = listOfNotNull(
                            if (grouped) timeOf(record.viewTime.time) else "$day 加入",
                            positions[normalizeLink(record.link)]?.let { "读到 ${(it.fraction * 100).toInt()}%" }
                        ).joinToString(" · ")
                    )
                }
                DocRow(item, { opener.open(item) }, marks = marks.of(record.link).copy(later = false),
                    selected = opener.isOpen(record.link), onLongClick = { menu.show(item) })
            }
        }
    }
    DocMenu(menu, marks, removeLabel, onRemove)
}

private val dayFormat = DateTimeFormatter.ofPattern("yyyy年M月d日")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

internal fun dayLabel(millis: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val day = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    return when (day) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> dayFormat.format(day)
    }
}

private fun timeOf(millis: Long) = timeFormat.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

@Composable
private fun BoxList(padding: PaddingValues) {
    val navigator = LocalNavigator.current
    val boxes by remember { UserLibrary.boxes() }.collectAsStateWithLifecycle(null)
    val counts by remember { UserLibrary.boxCounts() }.collectAsStateWithLifecycle(emptyMap())
    var selected by remember { mutableStateOf<ScpLikeBox?>(null) }
    var renaming by remember { mutableStateOf<ScpLikeBox?>(null) }
    var deleting by remember { mutableStateOf<ScpLikeBox?>(null) }
    val shown = boxes ?: return SkeletonRows(3)
    if (shown.isEmpty()) return MessageState("还没有收藏", message = "在文章页点收藏，会放进默认收藏夹", icon = Icons.Outlined.BookmarkBorder)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        itemsIndexed(shown, key = { _, box -> box.id }) { _, box ->
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { navigator.push(Route.LikeBox(box.id, box.name)) }
                    .heightIn(min = 68.dp).padding(start = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(box.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("${counts[box.id] ?: 0}", style = MonoStyle, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = { selected = box }) { Icon(Icons.Outlined.MoreVert, contentDescription = "管理“${box.name}”") }
            }
        }
    }
    selected?.let { box ->
        ScpActionSheet(box.name, buildList {
            add(SheetAction("重命名", { renaming = box }))
            if (box.id != DEFAULT_BOX_ID) add(SheetAction("删除收藏夹", { deleting = box }, destructive = true))
        }) { selected = null }
    }
    renaming?.let { box ->
        ScpInputDialog("重命名收藏夹", "名称", box.name, "保存", "取消", allowBlank = false, onConfirm = {
            UserLibrary.renameBox(box.id, it.trim())
            renaming = null
        }, onDismiss = { renaming = null })
    }
    deleting?.let { box ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除“${box.name}”") },
            text = { Text("里面有 ${counts[box.id] ?: 0} 篇文档，要保留收藏吗？") },
            confirmButton = {
                TextButton(onClick = {
                    UserLibrary.deleteBox(box.id, keepDocuments = true)
                    deleting = null
                }) { Text("移到默认收藏夹") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        UserLibrary.deleteBox(box.id, keepDocuments = false)
                        deleting = null
                    }) { Text("一并取消收藏", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { deleting = null }) { Text("取消") }
                }
            }
        )
    }
}

@Composable
private fun ImportDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var text by remember { mutableStateOf("") }
    val numbers = remember(text) { DocNumber.parseList(text) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量加入待读") },
        text = {
            OutlinedTextField(
                text, { text = it }, Modifier.fillMaxWidth(), minLines = 4,
                label = { Text("编号") }, placeholder = { Text("173、cn 1000、049-j") },
                supportingText = { Text(if (text.isBlank()) "用逗号、顿号、空格或换行分隔" else "识别到 ${numbers.size} 个编号") }
            )
        },
        confirmButton = {
            TextButton(enabled = numbers.isNotEmpty(), onClick = {
                onDismiss()
                scope.launch {
                    val found = CatalogRepository.byLinks(numbers.map { it.link })
                    UserLibrary.addAllToLater(found.map { it.link to it.title })
                    val missing = numbers.size - found.size
                    snackbar.showSnackbar("已加入 ${found.size} 篇" + if (missing > 0) "，$missing 个编号在目录里找不到" else "")
                }
            }) { Text("加入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun LikeBoxScreen(boxId: Int, name: String) {
    val liked by remember(boxId) { UserLibrary.liked(boxId) }.collectAsStateWithLifecycle(null)
    val opener = rememberDocOpener()
    val marks = rememberMarks()
    val menu = rememberDocMenu()
    ListScreen(name, subtitle = liked?.let { "${it.size} 篇" } ?: " ") {
        val items = liked
        if (items == null) item { SkeletonRows(6) }
        else if (items.isEmpty()) item { MessageState("这个收藏夹是空的", icon = Icons.Outlined.BookmarkBorder) }
        else itemsIndexed(items, key = { _, it -> it.link }) { index, model ->
            Box(Modifier.animateItem()) {
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                val item = DocItem(model.link, model.title)
                DocRow(item, { opener.open(item) }, marks = marks.of(model.link).copy(liked = false),
                    selected = opener.isOpen(model.link), onLongClick = { menu.show(item) })
            }
        }
    }
    DocMenu(menu, marks)
}
