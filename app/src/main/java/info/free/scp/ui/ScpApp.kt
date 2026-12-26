package info.free.scp.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import info.free.scp.R
import info.free.scp.ScpApplication
import info.free.scp.Startup
import info.free.scp.ui.browse.BrowseScreen
import info.free.scp.ui.browse.DocListScreen
import info.free.scp.ui.browse.FeedScreen
import info.free.scp.ui.browse.RandomScreen
import info.free.scp.ui.browse.SearchScreen
import info.free.scp.ui.common.ScpConfirmDialog
import info.free.scp.ui.home.HomeScreen
import info.free.scp.ui.library.LibraryScreen
import info.free.scp.ui.library.LikeBoxScreen
import info.free.scp.ui.nav.ListDetailSceneStrategy
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Navigator
import info.free.scp.ui.nav.PANE_KEY
import info.free.scp.ui.nav.Route
import info.free.scp.ui.nav.Tab
import info.free.scp.ui.nav.rememberNavigator
import info.free.scp.ui.reader.ReaderBottomBarHeight
import info.free.scp.ui.reader.ReaderScreen
import info.free.scp.ui.reader.WebLoginScreen
import info.free.scp.ui.tag.TagDocsScreen
import info.free.scp.ui.tag.TagsScreen
import info.free.scp.ui.user.AboutScreen
import info.free.scp.ui.user.AiSettingsScreen
import info.free.scp.ui.user.DataScreen
import info.free.scp.ui.user.DiscoverScreen
import info.free.scp.ui.user.DraftEditScreen
import info.free.scp.ui.user.DraftsScreen
import info.free.scp.ui.user.MeScreen
import info.free.scp.ui.user.SettingsScreen
import kotlinx.coroutines.flow.StateFlow

val LocalSnackbar = staticCompositionLocalOf<SnackbarHostState> { error("Snackbar 未提供") }

/** 600dp 起用侧边栏，840dp 起双栏。 */
private val RailWidth = 600.dp
private val TwoPaneWidth = 840.dp

@Composable
fun ScpApp(pendingLink: StateFlow<String?>, onLinkOpened: () -> Unit) {
    val ready by Startup.ready.collectAsStateWithLifecycle()
    ReportDrawnWhen { ready } // 系统日志里的 Fully drawn，用来量启动时间
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (!ready) {
            StartupScreen()
            return@Surface
        }
        val navigator = rememberNavigator()
        val snackbar = remember { SnackbarHostState() }
        val link by pendingLink.collectAsStateWithLifecycle()
        LaunchedEffect(link) {
            link?.let {
                navigator.openLinked(it)
                onLinkOpened()
            }
        }
        val messages by Startup.messages.collectAsStateWithLifecycle()
        LaunchedEffect(messages) {
            if (messages.isNotEmpty()) {
                snackbar.showSnackbar(messages.joinToString("\n"), withDismissAction = true)
                Startup.clearMessages()
            }
        }
        CompositionLocalProvider(LocalNavigator provides navigator, LocalSnackbar provides snackbar) {
            AppScaffold(navigator, snackbar)
            MeteredCatalogPrompt()
        }
    }
}

/** 只在恢复备份、替换用户数据时看得到，平时用户数据在启动画面结束前就已就绪。 */
@Composable
private fun StartupScreen() {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(180.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        Text("正在准备用户数据", Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AppScaffold(navigator: Navigator, snackbar: SnackbarHostState) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= RailWidth
        val twoPane = maxWidth >= TwoPaneWidth
        val showRail = wide && !navigator.readerExpanded
        // 手机上只在各标签的首页显示底栏，进入列表或文章后把空间让给内容
        val showBottomBar = !wide && navigator.current.last() == navigator.tab.root
        // 导航栏已经让开的那一侧，页面不再重复留白
        val consumed = when {
            showRail -> WindowInsets.safeDrawing.only(WindowInsetsSides.Start)
            showBottomBar -> WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
            else -> WindowInsets(0)
        }
        Row(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = showRail,
                enter = expandHorizontally() + fadeIn(),
                exit = shrinkHorizontally() + fadeOut()
            ) { AppRail(navigator) }
            Column(Modifier.weight(1f)) {
                Box(Modifier.weight(1f).consumeWindowInsets(consumed)) {
                    Destinations(navigator, twoPane)
                    // 手机阅读页有自己的底栏，提示放在它上面
                    val aboveReaderBar = !wide && navigator.current.last() is Route.Reader
                    SnackbarHost(
                        snackbar,
                        Modifier.align(Alignment.BottomCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                            .padding(bottom = if (aboveReaderBar) ReaderBottomBarHeight else 0.dp)
                    )
                }
                if (showBottomBar) AppBottomBar(navigator)
            }
        }
    }
}

@Composable
private fun AppRail(navigator: Navigator) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        header = {
            Icon(
                painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
            Tab.entries.forEach { tab ->
                val selected = navigator.tab == tab
                NavigationRailItem(
                    selected = selected,
                    onClick = { navigator.select(tab) },
                    icon = { Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = null) },
                    label = { Text(tab.label) }
                )
            }
        }
    }
}

@Composable
private fun AppBottomBar(navigator: Navigator) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Tab.entries.forEach { tab ->
            val selected = navigator.tab == tab
            NavigationBarItem(
                selected = selected,
                onClick = { navigator.select(tab) },
                icon = { Icon(if (selected) tab.selectedIcon else tab.icon, contentDescription = null) },
                label = { Text(tab.label) }
            )
        }
    }
}

@Composable
private fun Destinations(navigator: Navigator, twoPane: Boolean) {
    val perTab = Tab.entries.associateWith { tab ->
        rememberDecoratedNavEntries(
            backStack = navigator.stack(tab),
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator()
            ),
            entryProvider = { key -> entryFor(tab, key) }
        )
    }
    // 其他标签的返回栈下面垫着首页：按返回先回到首页，再退出
    val home = perTab.getValue(Tab.HOME)
    val entries = if (navigator.tab == Tab.HOME) home else home + perTab.getValue(navigator.tab)
    val strategies = remember(twoPane) { listOf(ListDetailSceneStrategy<NavKey>(twoPane)) }
    NavDisplay(
        entries = entries,
        sceneStrategies = strategies,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            (fadeIn() + slideInHorizontally { it / 12 }) togetherWith fadeOut()
        },
        popTransitionSpec = {
            fadeIn() togetherWith (fadeOut() + slideOutHorizontally { it / 12 })
        },
        predictivePopTransitionSpec = {
            fadeIn() togetherWith (fadeOut() + slideOutHorizontally { it / 6 })
        },
        onBack = navigator::back
    )
    // 放大阅读时，返回键先恢复双栏
    BackHandler(enabled = twoPane && navigator.readerExpanded) { navigator.readerExpanded = false }
}

private fun entryFor(tab: Tab, key: NavKey): NavEntry<NavKey> {
    val route = key as Route
    return NavEntry(key, contentKey = "$tab/$route", metadata = mapOf(PANE_KEY to route.pane)) { Destination(route) }
}

@Composable
private fun Destination(route: Route) {
    when (route) {
        Route.Home -> HomeScreen()
        Route.Browse -> BrowseScreen()
        Route.Library -> LibraryScreen()
        Route.Me -> MeScreen()
        is Route.DocList -> DocListScreen(route.category)
        is Route.Search -> SearchScreen(route.query)
        Route.Tags -> TagsScreen()
        is Route.TagDocs -> TagDocsScreen(route.tag)
        is Route.Feed -> FeedScreen(route.kind)
        Route.Random -> RandomScreen()
        is Route.LikeBox -> LikeBoxScreen(route.boxId, route.name)
        Route.Settings -> SettingsScreen()
        Route.AiSettings -> AiSettingsScreen()
        Route.Data -> DataScreen()
        Route.About -> AboutScreen()
        Route.Discover -> DiscoverScreen()
        Route.Drafts -> DraftsScreen()
        is Route.DraftEdit -> DraftEditScreen(route.id)
        Route.WebLogin -> WebLoginScreen()
        is Route.Reader -> ReaderScreen(route.link, route.title, route.quote)
    }
}

/** 有新目录但当前是计费网络时，问一次。 */
@Composable
private fun MeteredCatalogPrompt() {
    val updates = ScpApplication.dataUpdates
    val state by updates.state.collectAsStateWithLifecycle()
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(state.catalogOffer, state.confirmMetered, state.busy) {
        if (!state.busy && updates.claimMeteredPrompt()) show = true
    }
    if (show) {
        ScpConfirmDialog(
            title = "有新的目录数据",
            message = "目录版本 ${state.catalogOffer}。当前是计费网络，现在下载吗？",
            confirmText = "下载",
            dismissText = "以后再说",
            onConfirm = {
                show = false
                updates.downloadCatalog()
            },
            onDismiss = { show = false }
        )
    }
}
