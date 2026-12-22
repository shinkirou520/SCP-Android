package info.free.scp.ui.tag

import android.icu.text.Collator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.ui.browse.DocList
import info.free.scp.ui.browse.DocOrder
import info.free.scp.ui.browse.LabelWithCount
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.ContentMaxWidth
import info.free.scp.ui.common.DocItem
import info.free.scp.ui.common.GroupLabel
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.common.SearchField
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.rememberMarks
import info.free.scp.ui.common.toDocItem
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun TagsScreen() {
    val tags by produceState<List<TagCount>?>(null) { value = toTagCounts(CatalogRepository.tags()) }
    TagsContent(tags)
}

@Composable
internal fun TagsContent(tags: List<TagCount>?) {
    val navigator = LocalNavigator.current
    var query by rememberSaveable { mutableStateOf("") }
    var byInitial by rememberSaveable { mutableStateOf(false) }
    val sections by produceState<List<TagSection>?>(null, tags, query, byInitial) {
        val all = tags ?: return@produceState
        value = withContext(Dispatchers.Default) {
            when {
                query.isNotBlank() -> searchTags(all, query).let { if (it.isEmpty()) emptyList() else listOf(TagSection("找到", it)) }
                byInitial -> {
                    val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
                    sectionsByInitial(all, { a, b -> collator.compare(a, b) }, pinyinInitialResolver())
                }
                else -> sectionsByHeat(all)
            }
        }
    }
    Scaffold(
        topBar = {
            Column(Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = ContentMaxWidth)) {
                ScpTopBar("标签", navigator::back, subtitle = tags?.let { "${it.size} 个" } ?: " ")
                SearchField(query, { query = it }, "搜索标签", Modifier.padding(horizontal = 16.dp))
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!byInitial, { byInitial = false }, { Text("按热度") })
                    FilterChip(byInitial, { byInitial = true }, { Text("按首字母") })
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            val shown = sections
            LazyColumn(
                Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp)
            ) {
                if (shown == null) item { SkeletonRows(6) }
                else if (shown.isEmpty()) item {
                    MessageState(if (query.isBlank()) "目录库里没有标签数据" else "没有匹配的标签",
                        message = if (query.isBlank()) "更新目录数据后再试" else null)
                }
                shown?.forEach { section ->
                    item { GroupLabel(section.label, "${section.tags.size}") }
                    // 一档可能有上千个标签，分段让列表按需排版；段尾可能留半行，所以段不能太短
                    items(section.tags.chunked(60)) { TagFlow(it) { tag -> navigator.push(Route.TagDocs(tag)) } }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagFlow(tags: List<TagCount>, onOpen: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tags.forEach { tag -> SuggestionChip({ onOpen(tag.name) }, { LabelWithCount(tag.name, tag.count) }) }
    }
}

@Composable
fun TagDocsScreen(tag: String) {
    val entries by produceState<List<info.free.scp.data.catalog.CatalogEntry>?>(null, tag) { value = CatalogRepository.byTag(tag) }
    val navigator = LocalNavigator.current
    val marks = rememberMarks()
    var order by rememberSaveable { mutableStateOf(DocOrder.RATING) }
    val items: List<DocItem>? = remember(entries, order) { entries?.let { all -> order.sort(all).map { it.toDocItem() } } }
    Scaffold(
        topBar = { ScpTopBar(tag, navigator::back, subtitle = items?.let { "标签 · ${it.size} 篇" } ?: "标签") },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(order == DocOrder.RATING, { order = DocOrder.RATING }, { Text("按评分") })
                    FilterChip(order == DocOrder.DEFAULT, { order = DocOrder.DEFAULT }, { Text("按目录") })
                }
                when {
                    items == null -> SkeletonRows(8)
                    items.isEmpty() -> MessageState("这个标签下没有文档")
                    else -> androidx.compose.runtime.key(order) {
                        DocList(items, marks, rememberLazyListState(), bottom = padding.calculateBottomPadding() + 24.dp)
                    }
                }
            }
        }
    }
}
