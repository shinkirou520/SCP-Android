package info.free.scp.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import info.free.scp.ui.common.launchGuarded
import info.free.scp.SCPConstants.ScpType
import info.free.scp.bean.ScpRecordModel
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.data.feed.FeedIndexUiState
import info.free.scp.data.feed.FeedKind
import info.free.scp.data.feed.FeedRepository
import info.free.scp.data.reading.ReadingPositions
import info.free.scp.data.reading.UserLibrary
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReadingItem(val link: String, val title: String, val progress: Float)

class HomeViewModel : ViewModel() {
    private val mutableFeed = MutableStateFlow(FeedIndexUiState())
    val feed = mutableFeed.asStateFlow()

    private val mutablePicks = MutableStateFlow<List<CatalogEntry>>(emptyList())
    val picks = mutablePicks.asStateFlow()

    /** 最近打开、还没读完的几篇。 */
    val continuing = UserLibrary.recent(30).map(::unfinished).flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var loadingFeed: Job? = null

    fun loadFeed() {
        loadingFeed?.cancel()
        mutableFeed.update { it.beginLoad() }
        loadingFeed = launchGuarded {
            launch {
                val created = FeedRepository.page(FeedKind.LATEST_CREATED, 1)
                mutableFeed.update { it.copy(create = it.create.finish(created)) }
            }
            launch {
                val translated = FeedRepository.page(FeedKind.LATEST_TRANSLATED, 1)
                mutableFeed.update { it.copy(translate = it.translate.finish(translated)) }
            }
        }
    }

    init {
        loadFeed()
        shufflePicks()
    }

    fun shufflePicks() {
        launchGuarded {
            mutablePicks.value = CatalogRepository.random(
                listOf(ScpType.SAVE_SERIES, ScpType.SAVE_SERIES_CN, ScpType.SAVE_TALES, ScpType.SAVE_TALES_CN), 4)
        }
    }

    private fun unfinished(records: List<ScpRecordModel>): List<ReadingItem> {
        val positions = ReadingPositions.instance.all()
        return records.mapNotNull { record ->
            val progress = positions[normalizeLink(record.link)]?.fraction ?: return@mapNotNull null
            ReadingItem(record.link, record.title, progress).takeIf { progress < FINISHED }
        }.take(8)
    }

    private companion object {
        const val FINISHED = 0.97f
    }
}
