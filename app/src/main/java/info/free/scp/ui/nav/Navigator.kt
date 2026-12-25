package info.free.scp.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import info.free.scp.util.normalizeLink

/** 每个底部标签一个返回栈，切换标签不丢位置。 */
class Navigator internal constructor(private val stacks: Map<Tab, MutableList<NavKey>>, tabState: MutableState<Tab>) {
    var tab by tabState
        private set

    /** 宽屏双栏时，把阅读页放大到整屏。 */
    var readerExpanded by mutableStateOf(false)

    fun stack(tab: Tab): List<NavKey> = stacks.getValue(tab)
    val current: List<NavKey> get() = stacks.getValue(tab)
    private val mutable get() = stacks.getValue(tab)

    /** 再点一次当前标签回到它的首页。 */
    fun select(target: Tab) {
        if (target == tab) mutable.apply { while (size > 1) removeAt(lastIndex) }
        tab = target
        readerExpanded = false
    }

    fun push(route: Route) {
        if (current.lastOrNull() != route) mutable.add(route)
    }

    /** 从列表打开：双栏时替换右侧的文章，而不是一篇篇叠上去。 */
    fun openFromList(link: String, title: String) {
        val open = current.lastOrNull() as? Route.Reader
        if (open != null && normalizeLink(open.link) == normalizeLink(link)) return
        while (current.lastOrNull() is Route.Reader) mutable.removeAt(mutable.lastIndex)
        mutable.add(Route.Reader(link, title))
    }

    /** 从正文里的链接打开：保留当前文章，返回时回到原处。 */
    fun openLinked(link: String, title: String = "", quote: String = "") {
        mutable.add(Route.Reader(link, title, quote = quote))
    }

    /** 上一篇 / 下一篇。 */
    fun replaceReader(link: String, title: String) {
        if (current.lastOrNull() is Route.Reader) mutable[mutable.lastIndex] = Route.Reader(link, title)
        else openLinked(link, title)
    }

    fun back() {
        when {
            mutable.size > 1 -> mutable.removeAt(mutable.lastIndex)
            tab != Tab.HOME -> tab = Tab.HOME
        }
        if (current.lastOrNull() !is Route.Reader) readerExpanded = false
    }

    /** 双栏列表里要高亮的那一篇。 */
    val openLink: String? get() = (current.lastOrNull() as? Route.Reader)?.let { normalizeLink(it.link) }
}

@Composable
fun rememberNavigator(): Navigator {
    val stacks: Map<Tab, NavBackStack<NavKey>> = Tab.entries.associateWith { rememberNavBackStack(it.root) }
    val tab = rememberSaveable { mutableStateOf(Tab.HOME) }
    return remember { Navigator(stacks, tab) }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("Navigator 未提供") }

/** 当前页面是否和阅读页并排显示。列表据此高亮打开的文章，阅读页据此决定要不要返回键。 */
val LocalTwoPane = staticCompositionLocalOf { false }
