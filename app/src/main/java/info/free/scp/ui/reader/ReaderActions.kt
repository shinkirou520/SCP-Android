package info.free.scp.ui.reader

import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import info.free.scp.data.detail.DetailLinkResolver
import info.free.scp.data.reading.UserLibrary
import info.free.scp.ui.LocalSnackbar
import info.free.scp.util.copyText
import info.free.scp.util.openInBrowser
import info.free.scp.util.toast
import kotlinx.coroutines.launch

/** 两条栏和菜单里的操作。 */
internal class ReaderActions(
    val onContents: () -> Unit,
    val onLike: () -> Unit,
    val onChooseBox: () -> Unit,
    val onRead: () -> Unit,
    val onLater: () -> Unit,
    val onComments: () -> Unit,
    val onAnalysis: () -> Unit,
    val onOriginal: (Boolean) -> Unit,
    val onStyle: () -> Unit,
    val onFind: () -> Unit,
    val onExpandAll: () -> Unit,
    val onTraditional: () -> Unit,
    val onWebMode: () -> Unit,
    val onReload: () -> Unit,
    val onBrowser: () -> Unit,
    val onCopyLink: () -> Unit,
    val onShareLink: () -> Unit,
    val onShareImage: () -> Unit
)

/** 整页共用一份，状态在点按时才读；每次重组都换新的话，两条栏和面板里的卡片全要跟着重组。 */
@Composable
internal fun rememberReaderActions(link: String, model: ReaderViewModel, page: ReaderPageState): ReaderActions {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    return remember(model, page, activity) { ReaderActions(
        onContents = { page.openContents() },
        onLike = {
            if (model.marks.value.liked) UserLibrary.unlike(link, model.state.value.title)
            else {
                UserLibrary.like(link, model.state.value.title)
                scope.launch {
                    val chosen = snackbar.showSnackbar("已加入默认收藏夹", "换收藏夹", duration = SnackbarDuration.Short)
                    if (chosen == SnackbarResult.ActionPerformed) page.sheet = ReaderSheet.BOXES
                }
            }
        },
        onChooseBox = { page.sheet = ReaderSheet.BOXES },
        onRead = {
            val read = !model.marks.value.read
            UserLibrary.setRead(link, model.state.value.title, read)
            scope.launch {
                val undone = snackbar.showSnackbar(if (read) "已标为已读" else "已标为未读", "撤销", duration = SnackbarDuration.Short)
                if (undone == SnackbarResult.ActionPerformed) UserLibrary.setRead(link, model.state.value.title, !read)
            }
        },
        onLater = { UserLibrary.setLater(link, model.state.value.title, !model.marks.value.later) },
        onComments = { page.side = if (page.side == SidePanel.COMMENTS) SidePanel.NONE else SidePanel.COMMENTS },
        onAnalysis = { page.side = if (page.side == SidePanel.ANALYSIS) SidePanel.NONE else SidePanel.ANALYSIS },
        onOriginal = { original ->
            scope.launch { if (!model.setOriginal(original)) context.toast("没能取到原页面的样式，请检查网络") }
        },
        onStyle = { page.sheet = ReaderSheet.STYLE },
        onFind = {
            page.web.evaluateJavascript("window.Reader&&Reader.expandAll()", null)
            page.finding = true
        },
        onExpandAll = { page.web.evaluateJavascript("window.Reader&&Reader.expandAll()", null) },
        onTraditional = { model.setTraditional(!model.state.value.traditional) },
        onWebMode = model::toggleWeb,
        onReload = { if (model.state.value.content == ReaderContent.Web) page.web.reload() else model.load(forceOnline = true) },
        onBrowser = { context.openInBrowser(DetailLinkResolver.toFullUrl(link)) },
        onCopyLink = { context.copyText(DetailLinkResolver.toFullUrl(link)) },
        onShareLink = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "${model.state.value.title}\n${DetailLinkResolver.toFullUrl(link)}")
            context.startActivity(Intent.createChooser(send, null))
        },
        onShareImage = {
            val host = activity
            if (host != null && !page.capturing) {
                page.capturing = true
                page.captured.floatValue = 0f
                page.capture = scope.launch {
                    try {
                        ReaderCapture.shareLongImage(host, page.web, model.state.value.title) { page.captured.floatValue = it }?.let { context.toast(it) }
                    } finally {
                        page.capturing = false
                    }
                }
            }
        }
    ) }
}
