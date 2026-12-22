package info.free.scp.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.LocalTwoPane

/** 带标题栏的滚动页面；宽屏上内容居中，不超过 [ContentMaxWidth]。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListScreen(
    title: String,
    subtitle: String? = null,
    root: Boolean = false,
    state: LazyListState = rememberLazyListState(),
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit
) {
    val navigator = LocalNavigator.current
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { ScpTopBar(title, if (root) null else navigator::back, scroll, subtitle, actions = actions) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            LazyColumn(Modifier.fillMaxSize(), state, contentPadding = padding.vertical(bottom = 24.dp), content = content)
        }
    }
}

/** 居中并限制宽度；左右避让已处理，上下留给列表自己做 contentPadding，内容可以从系统栏下滚过。 */
@Composable
fun Centered(padding: PaddingValues, content: @Composable () -> Unit) {
    val direction = LocalLayoutDirection.current
    Box(
        Modifier.fillMaxSize().padding(
            start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction)),
        contentAlignment = Alignment.TopCenter
    ) { Box(Modifier.widthIn(max = ContentMaxWidth).fillMaxSize()) { content() } }
}

fun PaddingValues.vertical(bottom: androidx.compose.ui.unit.Dp = 0.dp) =
    PaddingValues(top = calculateTopPadding(), bottom = calculateBottomPadding() + bottom)

/** 从列表打开文章，并返回某一行是否正在右侧显示。 */
class DocOpener(private val navigator: info.free.scp.ui.nav.Navigator, private val twoPane: Boolean) {
    fun open(item: DocItem) = navigator.openFromList(item.link, item.title)
    fun isOpen(link: String) = twoPane && navigator.openLink == info.free.scp.util.normalizeLink(link)
}

@Composable
fun rememberDocOpener(): DocOpener {
    val navigator = LocalNavigator.current
    val twoPane = LocalTwoPane.current
    return androidx.compose.runtime.remember(navigator, twoPane) { DocOpener(navigator, twoPane) }
}
