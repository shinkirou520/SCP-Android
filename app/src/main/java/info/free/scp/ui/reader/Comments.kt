package info.free.scp.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.bean.CommentModel
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.util.openInBrowser

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommentSheet(model: ReaderViewModel, onDismiss: () -> Unit, onLogin: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        CommentContent(model, onClose = null, onLogin = onLogin)
    }
}

@Composable
internal fun CommentPane(model: ReaderViewModel, onClose: () -> Unit, onLogin: () -> Unit) {
    Box(Modifier.fillMaxSize().statusBarsPadding()) { CommentContent(model, onClose, onLogin) }
}

@Composable
private fun CommentContent(model: ReaderViewModel, onClose: (() -> Unit)?, onLogin: () -> Unit) {
    val state by model.commentState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(model) { if (state !is CommentState.Loaded) model.loadComments() }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(listOfNotNull("评论", (state as? CommentState.Loaded)?.total).joinToString(" "), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            (state as? CommentState.Loaded)?.let { loaded ->
                IconButton(onClick = { context.openInBrowser(loaded.url) }) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "在浏览器中参与讨论")
                }
            }
            IconButton(onClick = model::loadComments) { Icon(Icons.Outlined.Refresh, contentDescription = "刷新评论") }
            if (onClose != null) {
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "关闭评论") }
            }
        }
        when (val current = state) {
            CommentState.Idle, CommentState.Loading -> SkeletonRows(5)
            CommentState.None -> MessageState("还没有评论", icon = Icons.Outlined.Forum)
            is CommentState.NeedsLogin -> MessageState(
                "讨论区需要登录", message = "中文站的讨论区只对登录的成员开放。登录一次后，应用会记住登录状态。",
                icon = Icons.Outlined.Lock, action = "登录 Wikidot", onAction = onLogin
            )
            is CommentState.Failed ->
                MessageState("评论加载失败", message = current.reason, icon = Icons.Outlined.CloudOff, action = "重试", onAction = model::loadComments)
            is CommentState.Loaded -> CommentList(current, model::loadMoreComments)
        }
    }
}

private data class FlatComment(val comment: CommentModel, val depth: Int)

private fun flatten(comments: List<CommentModel>, depth: Int = 0): List<FlatComment> =
    comments.flatMap { listOf(FlatComment(it, depth)) + flatten(it.reply, depth + 1) }

@Composable
internal fun CommentList(state: CommentState.Loaded, onMore: () -> Unit) {
    val rows = remember(state.comments) { flatten(state.comments) }
    LazyColumn(contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
        items(rows) { CommentRow(it) }
        if (state.page < state.pages) {
            item(key = "more") {
                // 滑到底自动加载下一页；失败后停下，等用户点重试
                LaunchedEffect(state.page) { if (!state.moreFailed) onMore() }
                TextButton(onClick = onMore, enabled = state.moreFailed, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    Text(if (state.moreFailed) "第 ${state.page + 1} 页没有加载出来，点击重试" else "正在加载第 ${state.page + 1} 页，共 ${state.pages} 页")
                }
            }
        }
    }
}

@Composable
private fun CommentRow(row: FlatComment) {
    val scheme = MaterialTheme.colorScheme
    Column {
        if (row.depth == 0) HorizontalDivider(color = scheme.outlineVariant)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start = 20.dp, end = 20.dp)) {
            // 楼中楼用竖线缩进，超过四层不再加深，避免手机上越挤越窄
            repeat(row.depth.coerceAtMost(4)) {
                VerticalDivider(Modifier.fillMaxHeight().padding(end = 11.dp), color = scheme.outlineVariant)
            }
            Column(Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.comment.username.ifEmpty { "匿名" }, color = scheme.primary, fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.bodyMedium)
                    Text(row.comment.time, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                if (row.comment.title.isNotBlank() && !row.comment.title.startsWith("Re:")) {
                    Text(row.comment.title, fontWeight = FontWeight.SemiBold)
                }
                SelectionContainer { Text(row.comment.comment, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
