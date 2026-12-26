package info.free.scp.ui.reader

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import info.free.scp.bean.CommentModel
import info.free.scp.bean.ScpLikeModel
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.detail.AuthorStyle
import info.free.scp.data.detail.AuthorStyles
import info.free.scp.data.detail.CommentRepository
import info.free.scp.data.detail.CommentResult
import info.free.scp.data.detail.DetailReadResult
import info.free.scp.data.reading.ReadingPositions
import info.free.scp.data.reading.UserLibrary
import info.free.scp.data.settings.AppSettings
import info.free.scp.service.DeviceConditions
import info.free.scp.service.HttpManager
import info.free.scp.ui.common.launchGuarded
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

sealed interface ReaderContent {
    data object Loading : ReaderContent
    data class Article(val html: String) : ReaderContent

    /** 直接浏览原站。 */
    data object Web : ReaderContent
    data class Unavailable(val title: String, val message: String, val canTryWeb: Boolean = false) : ReaderContent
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
    val traditional: Boolean = false,
    /** 作者写的样式；还没取到或没有网络时为 null。 */
    val author: AuthorStyle? = null,
    /** 当前用原版样式显示，而不是应用的统一样式。 */
    val original: Boolean = false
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
        val total: Int? = null,
        val loadingMore: Boolean = false,
        /** 下一页没取到，等用户点重试。 */
        val moreFailed: Boolean = false
    ) : CommentState
}

/** [opened]：这次打开已经记过阅读历史，比如系统回收进程后又恢复到这一页。 */
class ReaderViewModel(val link: String, initialTitle: String, private var opened: Boolean = false) : ViewModel() {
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

    /** 这次打开后读到多少，只用来决定什么时候准备下一篇。 */
    private val progress = MutableStateFlow(0f)

    private val comments = CommentRepository(HttpManager.client, { AppSettings.webCredentials })
    private val mutableComments = MutableStateFlow<CommentState>(CommentState.Idle)
    val commentState = mutableComments.asStateFlow()

    private var loading: Job? = null
    private var commenting: Job? = null
    private var following: Job? = null

    private val mutableHints = Channel<Unit>(Channel.CONFLATED)

    /** 打开之后才发现作者设计了主题：不擅自换掉正在看的页面，提示一下。 */
    val themeFound = mutableHints.receiveAsFlow()

    init {
        load()
    }

    fun load(forceOnline: Boolean = false) {
        loading?.cancel()
        val ready = if (forceOnline) null else ArticleLoader.peek(link)
        if (ready == null) mutableState.update { it.copy(content = ReaderContent.Loading) }
        loading = launchGuarded(::showFailure) {
            val article = ready ?: ArticleLoader.load(link, if (forceOnline) ArticleLoader.Source.ONLINE else ArticleLoader.Source.ANY) { found ->
                mutableState.update { it.copy(title = found?.title ?: it.title, entry = found) }
            }
            val title = article.entry?.title ?: (article.result as? DetailReadResult.Hit)?.title ?: state.value.title
            // 联网取正文时作者样式已经一起更新
            val author = AuthorStyles.cached(link) ?: state.value.author
            mutableState.update {
                it.copy(
                    title = title, entry = article.entry, content = contentOf(article.result), tags = article.tags,
                    previous = article.previous, next = article.next, author = author, original = prefersOriginal(author)
                )
            }
        }
    }

    /** 本地数据读不出来、正文处理出错等意外情况：显示原因和重试，不闪退。 */
    fun showFailure(failure: Exception) = mutableState.update {
        it.copy(content = ReaderContent.Unavailable("加载失败", "处理这篇文章时出错（${failure.message ?: failure.javaClass.simpleName}），可以重试，或用网页模式打开原页面", canTryWeb = true))
    }

    private fun prefersOriginal(author: AuthorStyle?): Boolean =
        author != null && (AuthorStyles.choice(link) ?: (author.themed && AppSettings.state.value.reader.authorTheme))

    /** 正文或原网页第一次显示出来才算读过：写入历史、移出待读、加积分。刷新、换样式、重试都不再算。 */
    fun markOpened() {
        val shown = state.value
        if (opened || (shown.content !is ReaderContent.Article && shown.content != ReaderContent.Web)) return
        opened = true
        UserLibrary.recordOpened(link, shown.title)
    }

    /** 页面显示出来之后再做的事：补上作者样式，看得出会接着读时准备下一篇。离开时由 [onHidden] 取消。 */
    fun onShown() {
        markOpened()
        if (following?.isActive == true) return
        following = launchGuarded({ }) { // 都是锦上添花的事，失败了不用打扰
            delay(800) // 让首屏和图片先走
            if ((state.value.author == null || AuthorStyles.isStale(link)) && HttpManager.isOnline()) {
                AuthorStyles.fetch(link)?.let { author ->
                    val news = state.value.author == null && author.themed && AuthorStyles.choice(link) == null
                    // 正在用原版样式看时不替换，免得页面重新加载
                    if (!state.value.original) mutableState.update { it.copy(author = author) }
                    if (news && AppSettings.state.value.reader.authorTheme) mutableHints.send(Unit)
                }
            }
            prepareNext()
        }
    }

    private suspend fun prepareNext() {
        val next = state.value.next ?: return
        delay(Prefetch.SETTLE)
        withTimeoutOrNull(Prefetch.PATIENCE) { progress.first { it >= Prefetch.PROGRESS } }
        val device = DeviceConditions.now()
        val network = Prefetch.fromNetwork(device, AppSettings.state.value.prefetchOnMobile)
        if (!Prefetch.fromDevice(device)) return
        ArticleLoader.prefetch(next.link, state.value.traditional, network)
        // 联网取到的正文已经顺便留下了作者样式
        if (network && AuthorStyles.cached(next.link) == null) AuthorStyles.fetch(next.link)
    }

    /** 离开这一页（打开了别的文章或返回）：不再准备下一篇，读到的位置马上存好。 */
    fun onHidden() {
        following?.cancel()
        ReadingPositions.instance.flush()
    }

    /** 返回 false 表示原页面的样式取不到。 */
    suspend fun setOriginal(original: Boolean): Boolean {
        val author = state.value.author ?: if (original) AuthorStyles.fetch(link) ?: return false else null
        AuthorStyles.choose(link, original)
        mutableState.update { it.copy(author = author, original = original && author != null) }
        return true
    }

    fun saveImageSizes(sizes: Map<String, Pair<Int, Int>>) {
        launchGuarded({ }) { ImageSizes.save(link, sizes) }
    }

    private fun contentOf(result: DetailReadResult): ReaderContent = when (result) {
        is DetailReadResult.Hit -> ReaderContent.Article(result.html)
        DetailReadResult.NotFound -> ReaderContent.Unavailable("页面不存在", "中文站还没有这篇文档，或者已被删除")
        DetailReadResult.Missing -> ReaderContent.Unavailable("没有公开的正文",
            "中文站有这个页面，但没有给出正文，可能是成人内容，或只对成员开放。可以用网页模式打开原页面", canTryWeb = true)
        DetailReadResult.Failed ->
            if (HttpManager.isOnline()) {
                ReaderContent.Unavailable("加载失败", "没能取到正文，可以重试，或用网页模式打开原页面", canTryWeb = true)
            } else {
                ReaderContent.Unavailable("加载失败", "当前没有网络，本地也没有这篇的正文。可以在“我的 → 本地数据”里下载离线正文")
            }
    }

    fun toggleWeb() {
        if (state.value.content == ReaderContent.Web) load()
        else {
            loading?.cancel()
            mutableState.update { it.copy(content = ReaderContent.Web) }
        }
    }

    fun setTraditional(traditional: Boolean) = mutableState.update { it.copy(traditional = traditional) }

    /** 页面发来的 `{fraction, anchor}`。 */
    fun savePosition(message: JSONObject) =
        savePosition(message.optDouble("fraction", 0.0).toFloat(), message.optString("anchor").replace("|", ""))

    /** 离开页面或退到后台时的最后一次，不等合并，马上写。 */
    fun saveLastPosition(message: JSONObject?) {
        message?.let(::savePosition)
        ReadingPositions.instance.flush()
    }

    private fun savePosition(fraction: Float, anchor: String) {
        position = fraction to anchor
        progress.value = fraction
        ReadingPositions.instance.save(link, fraction, anchor)
    }

    fun loadComments() {
        if (mutableComments.value is CommentState.Loading) return
        mutableComments.value = CommentState.Loading
        commenting?.cancel()
        commenting = launchGuarded({ mutableComments.value = CommentState.Failed("评论没有处理成功") }) {
            mutableComments.value = when (val result = comments.load(link)) {
                CommentResult.None -> CommentState.None
                is CommentResult.NeedsLogin -> CommentState.NeedsLogin(result.threadUrl)
                is CommentResult.Failed -> CommentState.Failed(result.reason)
                is CommentResult.Loaded -> CommentState.Loaded(result.comments, 1, result.pages, result.threadUrl, result.total)
            }
        }
    }

    fun loadMoreComments() {
        val current = mutableComments.value as? CommentState.Loaded ?: return
        if (current.loadingMore || current.page >= current.pages) return
        mutableComments.value = current.copy(loadingMore = true, moreFailed = false)
        commenting = launchGuarded({ mutableComments.value = current.copy(moreFailed = true) }) {
            val more = comments.loadPage(current.url, current.page + 1)
            mutableComments.value = if (more is CommentResult.Loaded) {
                current.copy(
                    comments = current.comments + more.comments, page = current.page + 1, pages = maxOf(current.page + 1, more.pages), moreFailed = false
                )
            } else current.copy(moreFailed = true)
        }
    }
}
