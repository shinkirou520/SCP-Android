package info.free.scp.ui.nav

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.ViewModule
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation3.runtime.NavKey
import info.free.scp.data.catalog.Category
import info.free.scp.data.feed.FeedKind
import kotlinx.serialization.Serializable
import java.util.UUID

/** 宽屏上怎么摆：LIST 固定在左侧、右侧是阅读页；SINGLE 占满整个内容区。 */
enum class Pane { SINGLE, LIST, READER }

@Serializable
sealed interface Route : NavKey {
    val pane: Pane get() = Pane.SINGLE

    @Serializable data object Home : Route
    @Serializable data object Browse : Route
    @Serializable data object Library : Route { override val pane get() = Pane.LIST }
    @Serializable data object Me : Route

    @Serializable data class DocList(val category: Category) : Route { override val pane get() = Pane.LIST }
    @Serializable data class Search(val query: String = "") : Route { override val pane get() = Pane.LIST }
    @Serializable data object Tags : Route
    @Serializable data class TagDocs(val tag: String) : Route { override val pane get() = Pane.LIST }
    @Serializable data class Feed(val kind: FeedKind) : Route { override val pane get() = Pane.LIST }
    @Serializable data object Random : Route { override val pane get() = Pane.LIST }
    @Serializable data class LikeBox(val boxId: Int, val name: String) : Route { override val pane get() = Pane.LIST }

    @Serializable data object Settings : Route
    @Serializable data object AiSettings : Route
    @Serializable data object Data : Route
    @Serializable data object About : Route
    @Serializable data object Discover : Route
    @Serializable data object Drafts : Route
    @Serializable data class DraftEdit(val id: Int) : Route
    @Serializable data object WebLogin : Route

    /** [visit] 让同一篇文章可以在返回栈里出现多次（文中互相链接时）。[quote] 是打开后要跳到的那句原文。 */
    @Serializable
    data class Reader(
        val link: String, val title: String = "", val visit: String = UUID.randomUUID().toString(), val quote: String = ""
    ) : Route {
        override val pane get() = Pane.READER
    }
}

enum class Tab(val root: Route, val label: String, val icon: ImageVector, val selectedIcon: ImageVector) {
    HOME(Route.Home, "首页", Icons.Outlined.Home, Icons.Filled.Home),
    BROWSE(Route.Browse, "目录", Icons.Outlined.ViewModule, Icons.Filled.ViewModule),
    LIBRARY(Route.Library, "书架", Icons.Outlined.CollectionsBookmark, Icons.Filled.CollectionsBookmark),
    ME(Route.Me, "我的", Icons.Outlined.Person, Icons.Filled.Person)
}
