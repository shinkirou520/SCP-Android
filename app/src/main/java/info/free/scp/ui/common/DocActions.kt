package info.free.scp.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import info.free.scp.data.detail.DetailLinkResolver
import info.free.scp.data.reading.UserLibrary
import info.free.scp.util.copyText
import info.free.scp.util.normalizeLink

/** 已读、收藏、待读三个集合；行内按链接查，数据库一变所有列表跟着变。 */
class MarkLookup(read: State<Set<String>>, liked: State<Set<String>>, later: State<Set<String>>) {
    private val sets by derivedStateOf { Triple(read.value, liked.value, later.value) }
    fun of(link: String): DocMarks {
        val key = normalizeLink(link)
        return DocMarks(key in sets.first, key in sets.second, key in sets.third)
    }
}

@Composable
fun rememberMarks(): MarkLookup {
    val read = UserLibrary.readLinks.collectAsStateWithLifecycle()
    val liked = UserLibrary.likedLinks.collectAsStateWithLifecycle()
    val later = UserLibrary.laterLinks.collectAsStateWithLifecycle()
    return remember { MarkLookup(read, liked, later) }
}

class DocMenuState {
    var item by mutableStateOf<DocItem?>(null)
        private set

    fun show(item: DocItem) {
        this.item = item
    }

    fun hide() {
        item = null
    }
}

@Composable
fun rememberDocMenu() = remember { DocMenuState() }

/** 长按文档行的操作面板。[onRemove] 用于历史、待读等可移除的列表。 */
@Composable
fun DocMenu(state: DocMenuState, marks: MarkLookup, removeLabel: String? = null, onRemove: (DocItem) -> Unit = {}) {
    val item = state.item ?: return
    val context = LocalContext.current
    val current = marks.of(item.link)
    ScpActionSheet(
        title = item.title,
        onDismiss = state::hide,
        actions = buildList {
            add(SheetAction(if (current.later) "移出待读" else "加入待读", {
                UserLibrary.setLater(item.link, item.title, !current.later)
            }, Icons.Outlined.Schedule))
            add(SheetAction(if (current.liked) "取消收藏" else "收藏到默认收藏夹", {
                if (current.liked) UserLibrary.unlike(item.link, item.title) else UserLibrary.like(item.link, item.title)
            }, if (current.liked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder))
            add(SheetAction(if (current.read) "标为未读" else "标为已读", {
                UserLibrary.setRead(item.link, item.title, !current.read)
            }, Icons.Outlined.CheckCircle))
            add(SheetAction("复制链接", {
                context.copyText(DetailLinkResolver.toFullUrl(item.link))
            }, Icons.Outlined.ContentCopy))
            if (removeLabel != null) {
                add(SheetAction(removeLabel, { onRemove(item) }, Icons.Outlined.RemoveCircleOutline, destructive = true))
            }
        }
    )
}
