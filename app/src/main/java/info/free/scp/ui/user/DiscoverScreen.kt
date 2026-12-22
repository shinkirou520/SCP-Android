package info.free.scp.ui.user

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import info.free.scp.ScpApplication
import info.free.scp.data.discover.DiscoverCatalog
import info.free.scp.ui.common.ListScreen
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.SectionHeader
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.util.openInBrowser

@Composable
fun DiscoverScreen() {
    val catalog by remember { ScpApplication.discoverRepository.catalogs() }.collectAsStateWithLifecycle(null)
    DiscoverContent(catalog)
}

@Composable
internal fun DiscoverContent(catalog: DiscoverCatalog?) = ListScreen("发现") {
    if (catalog == null) {
        item { SkeletonRows(6) }
        return@ListScreen
    }
    if (catalog.games.isEmpty() && catalog.portals.isEmpty()) item { MessageState("暂无内容") }
    if (catalog.portals.isNotEmpty()) {
        item { SectionHeader("传送门") }
        items(catalog.portals) { LinkRow(it.title, null, it.logo, it.url) }
    }
    if (catalog.games.isNotEmpty()) {
        item { SectionHeader("游戏") }
        items(catalog.games) { game ->
            LinkRow(
                game.name, listOf(game.platform + if (game.delisted) " · 已下架" else "", game.desc).filter { it.isNotBlank() }.joinToString("\n"),
                game.cover, game.link
            )
        }
    }
}

@Composable
private fun LinkRow(title: String, summary: String?, image: String?, url: String?) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth()
            .then(if (url != null) Modifier.clickable(role = Role.Button) { context.openInBrowser(url) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHighest)
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (!summary.isNullOrBlank()) {
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (url == null) Text("链接不可用", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}
