package info.free.scp.ui.nav

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import info.free.scp.ui.common.MessageState

internal const val PANE_KEY = "pane"
private val ListPaneWidth = 380.dp

/**
 * 左列表、右阅读。场景的 key 只取决于列表，所以换文章时列表原地不动；
 * 放大阅读页只是把列表宽度收到 0，WebView 不会重建。
 */
internal data class ListDetailScene<T : Any>(
    override val key: Any,
    override val previousEntries: List<NavEntry<T>>,
    val list: NavEntry<T>,
    val detail: NavEntry<T>?
) : Scene<T> {
    override val entries: List<NavEntry<T>> = listOfNotNull(list, detail)

    override val content: @Composable () -> Unit = {
        val navigator = LocalNavigator.current
        val listWidth by animateDpAsState(
            if (navigator.readerExpanded && detail != null) 0.dp else ListPaneWidth, label = "listPane")
        CompositionLocalProvider(LocalTwoPane provides true) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Start) {
                Box(
                    Modifier.width(listWidth).fillMaxHeight().clipToBounds()
                        .wrapContentWidth(Alignment.End, unbounded = true)
                ) { Box(Modifier.requiredWidth(ListPaneWidth)) { list.Content() } }
                if (listWidth > 0.dp) VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                AnimatedContent(
                    targetState = detail,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentKey = { it?.contentKey },
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "readerPane"
                ) { shown ->
                    if (shown != null) shown.Content()
                    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MessageState(
                            "选择一篇文档",
                            message = "从左侧列表打开，会在这里显示",
                            icon = Icons.AutoMirrored.Outlined.MenuBook
                        )
                    }
                }
            }
        }
    }
}

internal class ListDetailSceneStrategy<T : Any>(private val enabled: Boolean) : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        if (!enabled) return null
        val listIndex = entries.indexOfLast { it.pane != Pane.READER }
        val list = entries.getOrNull(listIndex)?.takeIf { it.pane == Pane.LIST } ?: return null
        val detail = entries.last().takeIf { it.pane == Pane.READER }
        return ListDetailScene(
            key = "list-detail:" + list.contentKey,
            previousEntries = entries.dropLast(1),
            list = list,
            detail = detail
        )
    }

    private val NavEntry<T>.pane: Pane get() = metadata[PANE_KEY] as? Pane ?: Pane.SINGLE
}
