package info.free.scp.ui.browse

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import info.free.scp.SCPConstants.ScpType
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.ui.common.Centered
import info.free.scp.ui.common.DocItem
import info.free.scp.ui.common.ScpTopBar
import info.free.scp.ui.common.SkeletonRows
import info.free.scp.ui.common.rememberMarks
import info.free.scp.ui.common.toDocItem
import info.free.scp.ui.nav.LocalNavigator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class RandomKind(val label: String, internal val types: List<Int>) {
    ALL("全部", listOf(ScpType.SAVE_SERIES, ScpType.SAVE_SERIES_CN, ScpType.SAVE_TALES, ScpType.SAVE_TALES_CN,
        ScpType.SAVE_JOKE, ScpType.SAVE_JOKE_CN, ScpType.SAVE_WANDER, ScpType.SAVE_WANDER_CN, ScpType.SAVE_GOI)),
    SCP("SCP", listOf(ScpType.SAVE_SERIES, ScpType.SAVE_SERIES_CN)),
    CN("中分原创", listOf(ScpType.SAVE_SERIES_CN, ScpType.SAVE_TALES_CN)),
    TALE("故事", listOf(ScpType.SAVE_TALES, ScpType.SAVE_TALES_CN)),
    JOKE("搞笑", listOf(ScpType.SAVE_JOKE, ScpType.SAVE_JOKE_CN))
}

class RandomViewModel : ViewModel() {
    private val mutableKind = MutableStateFlow(RandomKind.ALL)
    val kind = mutableKind.asStateFlow()
    private val mutableItems = MutableStateFlow<List<DocItem>?>(null)
    val items = mutableItems.asStateFlow()

    init {
        shuffle()
    }

    fun select(kind: RandomKind) {
        mutableKind.value = kind
        shuffle()
    }

    fun shuffle() {
        viewModelScope.launch { mutableItems.value = CatalogRepository.random(kind.value.types, 20).map { it.toDocItem() } }
    }
}

@Composable
fun RandomScreen() {
    val model = viewModel { RandomViewModel() }
    val kind by model.kind.collectAsStateWithLifecycle()
    val items by model.items.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    val marks = rememberMarks()
    val list = rememberLazyListState()
    LaunchedEffect(items) { list.scrollToItem(0) }
    Scaffold(
        topBar = { ScpTopBar("随机阅读", navigator::back) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text("换一批") }, icon = { Icon(Icons.Outlined.Casino, contentDescription = null) }, onClick = model::shuffle)
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Centered(padding) {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) { RandomKind.entries.forEach { FilterChip(it == kind, { model.select(it) }, { Text(it.label) }) } }
                val shown = items
                if (shown == null) SkeletonRows(8)
                else DocList(shown, marks, list, bottom = padding.calculateBottomPadding() + 96.dp)
            }
        }
    }
}
