package info.free.scp.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import info.free.scp.Startup
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.CatalogGroup
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.data.catalog.Category
import info.free.scp.data.catalog.ObjectClass
import info.free.scp.data.settings.AppSettings
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.DocItem
import info.free.scp.ui.common.DocMenu
import info.free.scp.ui.common.DocRow
import info.free.scp.ui.common.MarkLookup
import info.free.scp.ui.common.MessageState
import info.free.scp.ui.common.ScpDropdownMenu
import info.free.scp.ui.common.ScpMenuItem
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.launchGuarded
import info.free.scp.ui.common.rememberDocMenu
import info.free.scp.ui.common.rememberDocOpener
import info.free.scp.ui.common.rememberMarks
import info.free.scp.ui.common.toDocItem
import info.free.scp.ui.nav.LocalNavigator
import info.free.scp.ui.nav.Route
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class DocOrder(val label: String) {
    DEFAULT("默认顺序"), REVERSED("倒序"), RATING("评分从高到低"), NEWEST("最近发布");

    internal fun sort(entries: List<CatalogEntry>): List<CatalogEntry> = when (this) {
        DEFAULT -> entries
        REVERSED -> entries.asReversed()
        RATING -> entries.sortedByDescending { it.rating ?: Int.MIN_VALUE }
        NEWEST -> entries.map { it to it.createdAt }.sortedWith(compareByDescending(nullsFirst()) { it.second }).map { it.first }
    }

    /** 主站系列大多没有评分和时间，数据不到一半时不给这个选项。 */
    internal fun available(entries: List<CatalogEntry>): Boolean = when (this) {
        RATING -> entries.count { it.rating != null } * 2 >= entries.size
        NEWEST -> entries.count { !it.created.isNullOrBlank() } * 2 >= entries.size
        else -> true
    }
}

data class DocListState(
    val groups: List<CatalogGroup> = emptyList(),
    val group: String? = null,
    /** null 表示还在读。 */
    val entries: List<CatalogEntry>? = null
)

class DocListViewModel(private val category: Category) : ViewModel() {
    private val mutableState = MutableStateFlow(DocListState())
    val state = mutableState.asStateFlow()
    private var loading: Job? = null

    init {
        launchGuarded {
            val groups = CatalogRepository.groups(category)
            mutableState.update { it.copy(groups = groups) }
            // 编号系列一次只读一千篇；其他分类默认显示全部
            select(if (category.grouping == info.free.scp.data.catalog.Grouping.NUMBER) groups.firstOrNull()?.key else null)
        }
    }

    fun select(group: String?) {
        loading?.cancel()
        mutableState.update { it.copy(group = group, entries = null) }
        loading = launchGuarded({
            Startup.report("目录没有读出来：${it.message ?: it.javaClass.simpleName}")
            mutableState.update { state -> state.copy(entries = emptyList()) }
        }) {
            val entries = CatalogRepository.entries(category, group)
            mutableState.update { it.copy(entries = entries) }
        }
    }
}

@Composable
fun DocListScreen(category: Category) {
    val model = viewModel { DocListViewModel(category) }
    val state by model.state.collectAsStateWithLifecycle()
    DocListContent(category, state, model::select)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DocListContent(category: Category, state: DocListState, onSelect: (String?) -> Unit) {
    val navigator = LocalNavigator.current
    val settings by AppSettings.state.collectAsStateWithLifecycle()
    val marks = rememberMarks()
    var order by rememberSaveable { mutableStateOf(DocOrder.DEFAULT) }
    var objectClass by rememberSaveable { mutableStateOf<ObjectClass?>(null) }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val list = rememberLazyListState()
    val entries = state.entries
    val classes = remember(entries) {
        val present = entries.orEmpty().mapNotNullTo(HashSet()) { ObjectClass.of(it.objectClass) }
        ObjectClass.entries.filter { it in present }
    }
    val orders = remember(entries) { DocOrder.entries.filter { it.available(entries.orEmpty()) } }
    if (order !in orders) order = DocOrder.DEFAULT
    val sorted = remember(entries, order, objectClass) {
        entries?.let { all -> order.sort(all.filter { objectClass == null || it.objectClass == objectClass?.key }).map { it.toDocItem() } }
    }
    // 正在读的那篇保留在列表里，不会一标已读就从眼前消失
    val shown by remember(sorted, settings.hideRead) {
        derivedStateOf {
            if (!settings.hideRead) sorted
            else navigator.openLink.let { open -> sorted?.filter { !marks.of(it.link).read || open == normalizeLink(it.link) } }
        }
    }
    val docs = shown

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            ScpTopBar(category.title, navigator::back, scroll, subtitle = docs?.let { "${it.size} 篇" } ?: " ") {
                IconButton(onClick = { navigator.push(Route.Search()) }) { Icon(Icons.Outlined.Search, contentDescription = "搜索") }
                OrderMenu(orders, order) { order = it }
                FilterMenu(classes, objectClass, settings.hideRead) { objectClass = it }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                if (state.groups.size > 1) {
                    GroupChips(state.groups, state.group, category.grouping != info.free.scp.data.catalog.Grouping.NUMBER, onSelect)
                }
                LaunchedEffect(state.group, order, objectClass) { if (list.firstVisibleItemIndex > 0) list.scrollToItem(0) }
                when {
                    docs == null -> SkeletonRows(8)
                    docs.isEmpty() -> MessageState(
                        "没有符合条件的文档",
                        message = if (settings.hideRead) "已读文档被隐藏了，可以在筛选里重新显示" else null
                    )
                    else -> DocList(docs, marks, list, bottom = padding.calculateBottomPadding() + 24.dp)
                }
            }
        }
    }
}

@Composable
private fun OrderMenu(orders: List<DocOrder>, current: DocOrder, onSelect: (DocOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = "排序：${current.label}") }
        ScpDropdownMenu(open, { open = false }) {
            orders.forEach {
                ScpMenuItem(it.label, {
                    open = false
                    onSelect(it)
                }, checked = it == current)
            }
        }
    }
}

@Composable
private fun FilterMenu(classes: List<ObjectClass>, current: ObjectClass?, hideRead: Boolean, onSelect: (ObjectClass?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val active = current != null || hideRead
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.FilterList, contentDescription = "筛选",
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ScpDropdownMenu(open, { open = false }) {
            ScpMenuItem("隐藏已读", {
                open = false
                AppSettings.update { copy(hideRead = !this.hideRead) }
            }, checked = hideRead)
            if (classes.isNotEmpty()) {
                HorizontalDivider()
                ScpMenuItem("全部等级", {
                    open = false
                    onSelect(null)
                }, checked = current == null)
                classes.forEach {
                    ScpMenuItem(it.label, {
                        open = false
                        onSelect(it)
                    }, checked = it == current)
                }
            }
        }
    }
}

@Composable
internal fun GroupChips(groups: List<CatalogGroup>, selected: String?, allowAll: Boolean, onSelect: (String?) -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(groups) {
        val index = groups.indexOfFirst { it.key == selected }
        if (index > 0) state.scrollToItem(index)
    }
    LazyRow(
        Modifier.fillMaxWidth(), state,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (allowAll) item(key = "all") { FilterChip(selected == null, { onSelect(null) }, { Text("全部") }) }
        items(groups, key = { it.key }) { group ->
            FilterChip(selected == group.key, { onSelect(group.key) }, { LabelWithCount(group.label, group.count) })
        }
    }
}

@Composable
internal fun LabelWithCount(label: String, count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(label)
        Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = androidx.compose.material3.LocalContentColor.current.copy(alpha = 0.6f))
    }
}

/**
 * 目录、搜索、标签、榜单共用的文档列表。没有给每行指定 key：换关键词、换排序后内容整个不同，
 * 有 key 的话列表会追着原来第一行跑到它的新位置，而不是从头看起。
 */
@Composable
internal fun DocList(
    items: List<DocItem>,
    marks: MarkLookup,
    state: LazyListState,
    modifier: Modifier = Modifier,
    bottom: androidx.compose.ui.unit.Dp = 24.dp,
    highlight: String? = null,
    ranked: Boolean = false,
    footer: (@Composable () -> Unit)? = null
) {
    val opener = rememberDocOpener()
    val menu = rememberDocMenu()
    LazyColumn(modifier.fillMaxSize(), state, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = bottom)) {
        itemsIndexed(items, contentType = { _, _ -> "doc" }) { index, item ->
            if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                if (ranked) RankNumber(index + 1)
                DocRow(item, { opener.open(item) }, Modifier.weight(1f), marks.of(item.link), opener.isOpen(item.link), highlight,
                    onLongClick = { menu.show(item) })
            }
        }
        footer?.let { item(key = "footer") { it() } }
    }
    DocMenu(menu, marks)
}

@Composable
private fun RankNumber(rank: Int) {
    Text(
        rank.toString(), Modifier.padding(start = 16.dp),
        style = info.free.scp.ui.theme.MonoStyle,
        color = if (rank <= 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    )
}
