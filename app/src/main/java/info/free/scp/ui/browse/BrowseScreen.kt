package info.free.scp.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.data.catalog.Category
import info.free.scp.data.catalog.CategorySection
import info.free.scp.data.feed.FeedKind
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import info.free.scp.ui.theme.MonoStyle

@Composable
fun BrowseScreen() {
    val counts by produceState<Map<Category, Int>>(emptyMap()) { value = CatalogRepository.categoryCounts() }
    BrowseContent(counts)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowseContent(counts: Map<Category, Int>) {
    val navigator = LocalNavigator.current
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            ScpTopBar("目录", null, scroll, fullWidth = true) {
                IconButton(onClick = { navigator.push(Route.Search()) }) {
                    Icon(Icons.Outlined.Search, contentDescription = "搜索")
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(160.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CategorySection.entries.forEach { section ->
                item(key = section, span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        section.title, Modifier.padding(top = 12.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                items(Category.entries.filter { it.section == section }, key = { it }) { category ->
                    CategoryCard(category, counts[category], section == CategorySection.MAIN) {
                        navigator.push(Route.DocList(category))
                    }
                }
            }
            item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("更多方式", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MoreCard("标签", Icons.Outlined.Tag, Modifier.weight(1f)) { navigator.push(Route.Tags) }
                        MoreCard("榜单", Icons.AutoMirrored.Outlined.TrendingUp, Modifier.weight(1f)) {
                            navigator.push(Route.Feed(FeedKind.TOP_ALL))
                        }
                        MoreCard("随机", Icons.Outlined.Casino, Modifier.weight(1f)) { navigator.push(Route.Random) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryCard(category: Category, count: Int?, emphasized: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (emphasized) scheme.primaryContainer else scheme.surface,
        contentColor = if (emphasized) scheme.onPrimaryContainer else scheme.onSurface
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(category.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                category.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (emphasized) scheme.onPrimaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant
            )
            Text(
                count?.toString().orEmpty(), Modifier.padding(top = 14.dp), style = MonoStyle, fontSize = 20.sp, lineHeight = 24.sp,
                color = if (emphasized) scheme.onPrimaryContainer else scheme.primary
            )
        }
    }
}

@Composable
private fun MoreCard(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = modifier, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(
            Modifier.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = null)
            Text(label)
        }
    }
}
