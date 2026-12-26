package info.free.scp.ui.user

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import info.free.scp.Startup
import info.free.scp.bean.DraftModel
import info.free.scp.data.draft.DraftRepository
import info.free.scp.data.draft.DraftSaving
import info.free.scp.data.draft.DraftSession
import info.free.scp.data.draft.DraftText
import info.free.scp.ui.LocalSnackbar
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.library.dayLabel
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import info.free.scp.util.copyText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val drafts = DraftRepository()

/** 草稿的写入按顺序执行，不随页面退出而取消。 */
private val draftWriter = Dispatchers.IO.limitedParallelism(1)

@Composable
fun DraftsScreen() {
    val navigator = LocalNavigator.current
    val list by remember { drafts.draftList }.collectAsStateWithLifecycle(null)
    var deleting by remember { mutableStateOf<DraftModel?>(null) }
    ListScreen("草稿箱", actions = {
        IconButton(onClick = { navigator.push(Route.DraftEdit(0)) }) { Icon(Icons.Outlined.Add, contentDescription = "新建草稿") }
    }) {
        val shown = list
        if (shown == null) item { SkeletonRows(4) }
        else if (shown.isEmpty()) item {
            MessageState("还没有草稿", message = "草稿只保存在本机，正式编写请到沙盒站", icon = Icons.Outlined.EditNote,
                action = "新建草稿", onAction = { navigator.push(Route.DraftEdit(0)) })
        } else itemsIndexed(shown, key = { _, it -> it.draftId }) { index, draft ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Column(
                Modifier.fillMaxWidth().combinedClickable(
                    role = Role.Button, onLongClickLabel = "删除", onLongClick = { deleting = draft },
                    onClick = { navigator.push(Route.DraftEdit(draft.draftId)) }
                ).padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Text(draft.title.ifBlank { "无标题" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(draft.content, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "${dayLabel(draft.lastModifyTime)} · ${draft.content.length} 字", Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    deleting?.let { draft ->
        ScpConfirmDialog("删除草稿", "删除“${draft.title.ifBlank { "无标题" }}”后无法找回。", "删除", "取消", onConfirm = {
            Startup.scope.launch(draftWriter) {
                try {
                    drafts.deleteDraft(draft.draftId)
                } catch (failure: Exception) {
                    Startup.report("草稿没有删掉：${failure.message ?: "写入失败"}")
                }
            }
            deleting = null
        }, onDismiss = { deleting = null }, destructive = true)
    }
}

class DraftEditViewModel(id: Int) : ViewModel() {
    internal val session = DraftSession(id, drafts, viewModelScope, Startup.scope, draftWriter)

    /** 离开页面或切到后台时调用。 */
    fun save() {
        session.save { Startup.report("草稿没有保存下来：${it.message ?: "写入失败"}") }
    }

    fun delete() {
        session.delete { Startup.report("草稿没有删掉：${it.message ?: "写入失败"}") }
    }
}

@Composable
fun DraftEditScreen(id: Int) {
    // 新草稿存过一次就有了编号；进程被回收后要接着编辑同一篇，而不是再建一篇
    var draftId by rememberSaveable { mutableIntStateOf(id) }
    val model = viewModel { DraftEditViewModel(draftId) }
    val session = model.session
    val text by session.text.collectAsStateWithLifecycle()
    val saving by session.saving.collectAsStateWithLifecycle()
    val unreadable by session.unreadable.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(session) { session.draftId.collect { draftId = it } }
    LifecycleStartEffect(model) { onStopOrDispose { model.save() } }
    LaunchedEffect(saving) {
        if (saving == DraftSaving.FAILED) {
            val chosen = snackbar.showSnackbar("草稿没有保存下来，请检查存储空间", "重试", duration = SnackbarDuration.Indefinite)
            if (chosen == SnackbarResult.ActionPerformed) session.save()
        }
    }
    val status = when (saving) {
        DraftSaving.SAVED -> "已保存"
        DraftSaving.PENDING -> "自动保存"
        DraftSaving.FAILED -> "保存失败"
        DraftSaving.GONE -> "草稿已被删除，不再保存"
    }
    Scaffold(
        topBar = {
            ScpTopBar("编辑草稿", navigator::back, subtitle = text?.let { "${it.content.length} 字 · $status" } ?: " ") {
                IconButton(onClick = { text?.let { context.copyText(it.title + "\n\n" + it.content) } }) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "复制全文")
                }
                IconButton(onClick = { deleting = true }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "删除草稿") }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            if (unreadable) MessageState("草稿没有读出来", Modifier.padding(padding), action = "重试", onAction = { session.load() })
            text?.let { (title, content) ->
                Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                    val colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                    )
                    TextField(title, { session.edit(DraftText(it, content)) }, Modifier.fillMaxWidth(), singleLine = true, colors = colors,
                        textStyle = MaterialTheme.typography.titleLarge, placeholder = { Text("标题", style = MaterialTheme.typography.titleLarge) })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    TextField(content, { session.edit(DraftText(title, it)) }, Modifier.fillMaxWidth().weight(1f), colors = colors, placeholder = { Text("正文") })
                }
            }
        }
    }
    if (deleting) {
        ScpConfirmDialog("删除草稿", "删除后无法找回。", "删除", "取消", onConfirm = {
            model.delete()
            deleting = false
            navigator.back()
        }, onDismiss = { deleting = false }, destructive = true)
    }
}
