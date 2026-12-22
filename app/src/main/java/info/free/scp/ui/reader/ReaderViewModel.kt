package info.free.scp.ui.reader

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import info.free.scp.bean.CommentModel
import info.free.scp.bean.ScpLikeModel
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.data.detail.CommentRepository
import info.free.scp.data.detail.CommentResult
import info.free.scp.data.detail.DetailReadResult
import info.free.scp.data.detail.DetailRepository
import info.free.scp.data.detail.parseTags
import info.free.scp.data.reading.ReadingPositions
import info.free.scp.data.reading.UserLibrary
import info.free.scp.data.settings.AppSettings
import info.free.scp.service.HttpManager
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ReaderContent {
    data object Loading : ReaderContent
    data class Article(val html: String) : ReaderContent

    /** 直接浏览原站。 */
    data object Web : ReaderContent
    data class Unavailable(val title: String, val message: String) : ReaderContent
}

@Immutable
data class ReaderUiState(
    val title: String,
    val entry: CatalogEntry? = null,
    val content: ReaderContent = ReaderContent.Loading,
    val tags: List<String> = emptyList(),
    val previous: CatalogEntry? = null,
    val next: CatalogEntry? = null,
    /** 只对当前这篇生效的繁简切换。 */
    val traditional: Boolean = false
) {
    val frame get() = ReaderFrame(title, entry, tags, previous, next)
}

@Immutable
data class ReaderMarks(val liked: Boolean = false, val read: Boolean = false, val later: Boolean = false, val boxId: Int = 0)

sealed interface CommentState {
    data object Idle : CommentState
    data object Loading : CommentState
    data object None : CommentState
    data class NeedsLogin(val url: String) : CommentState
    data class Failed(val reason: String) : CommentState
    data class Loaded(
        val comments: List<CommentModel>,
        val page: Int,
        val pages: Int,
        val url: String,
        val loadingMore: Boolean = false
    ) : CommentState
}

class ReaderViewModel(val link: String, initialTitle: String) : ViewModel() {
    private val mutableState = MutableStateFlow(
        ReaderUiState(title = initialTitle.ifBlank { link.trimStart('/') }, traditional = AppSettings.state.value.reader.traditional)
    )
    val state: StateFlow<ReaderUiState> = mutableState.asStateFlow()

    val marks: StateFlow<ReaderMarks> = combine(UserLibrary.document(link), UserLibrary.laterLinks) { row: ScpLikeModel?, later ->
        ReaderMarks(row?.like == true, row?.hasRead == true, normalizeLink(link) in later, row?.boxId ?: 0)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReaderMarks())

    /** 打开时的阅读位置；之后由页面持续更新，返回这一篇时用最新值。 */
    var position: Pair<Float, String>? = ReadingPositions.instance.get(link)?.let { it.fraction to it.anchor }
        private set

    private val comments = CommentRepository(HttpManager.client, { AppSettings.webCredentials })
    private val mutableComments = MutableStateFlow<CommentState>(CommentState.Idle)
    val commentState = mutableComments.asStateFlow()

    private var loading: Job? = null

    init {
        load()
    }

    fun load(forceOnline: Boolean = false) {
        loading?.cancel()
        mutableState.update { it.copy(content = ReaderContent.Loading) }
        loading = viewModelScope.launch {
            coroutineScope {
                val entry = async { CatalogRepository.byLink(link) }
                val body = async { if (forceOnline) DetailRepository.loadOnline(link) else DetailRepository.load(link) }
                val tags = async { CatalogRepository.tagsOf(link) }
                val found = entry.await()
                val previous = async { found?.let { CatalogRepository.previous(it) } }
                val next = async { found?.let { CatalogRepository.next(it) } }
                val title = found?.title ?: state.value.title
                // 目录信息先到先用，正文到了再一起排版
                mutableState.update { it.copy(title = title, entry = found) }
                UserLibrary.recordOpened(link, title)
                val result = body.await()
                // 新文章可能还没进目录库，标签依次从目录、正文库、网络取
                val shownTags = tags.await()
                    .ifEmpty { parseTags((result as? DetailReadResult.Hit)?.tags) }
                    .ifEmpty { if (found == null && result is DetailReadResult.Hit) DetailRepository.loadOnlineTags(link) else emptyList() }
                mutableState.update {
                    it.copy(
                        content = contentOf(result),
                        tags = shownTags,
                        previous = previous.await(),
                        next = next.await()
                    )
                }
            }
        }
    }

    private fun contentOf(result: DetailReadResult): ReaderContent = when (result) {
        is DetailReadResult.Hit -> ReaderContent.Article(result.html)
        DetailReadResult.NotFound -> ReaderContent.Unavailable("页面不存在", "中文站还没有这篇文档，或者已被删除")
        DetailReadResult.Missing -> ReaderContent.Unavailable("没有正文", "数据源里还没有这篇文档的正文，可以试试网页模式")
        DetailReadResult.Failed -> ReaderContent.Unavailable("加载失败",
            if (HttpManager.isOnline()) "正文服务器没有响应，可以重试或改用网页模式"
            else "当前没有网络，本地也没有这篇的正文。可以在“我的 → 本地数据”里下载离线正文")
    }

    fun toggleWeb() {
        if (state.value.content == ReaderContent.Web) load()
        else {
            loading?.cancel()
            mutableState.update { it.copy(content = ReaderContent.Web) }
        }
    }

    fun setTraditional(traditional: Boolean) = mutableState.update { it.copy(traditional = traditional) }

    fun savePosition(fraction: Float, anchor: String) {
        position = fraction to anchor
        ReadingPositions.instance.save(link, fraction, anchor)
    }

    fun loadComments() {
        if (mutableComments.value is CommentState.Loading) return
        mutableComments.value = CommentState.Loading
        viewModelScope.launch {
            mutableComments.value = when (val result = comments.load(link)) {
                CommentResult.None -> CommentState.None
                is CommentResult.NeedsLogin -> CommentState.NeedsLogin(result.threadUrl)
                is CommentResult.Failed -> CommentState.Failed(result.reason)
                is CommentResult.Loaded -> CommentState.Loaded(result.comments, 1, result.pages, result.threadUrl)
            }
        }
    }

    fun loadMoreComments() {
        val current = mutableComments.value as? CommentState.Loaded ?: return
        if (current.loadingMore || current.page >= current.pages) return
        mutableComments.value = current.copy(loadingMore = true)
        viewModelScope.launch {
            val more = comments.loadPage(current.url, current.page + 1)
            mutableComments.value = if (more is CommentResult.Loaded) {
                current.copy(comments = current.comments + more.comments, page = current.page + 1, loadingMore = false)
            } else current.copy(loadingMore = false)
        }
    }
}
