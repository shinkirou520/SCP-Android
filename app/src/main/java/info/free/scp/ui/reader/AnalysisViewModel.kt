package info.free.scp.ui.reader

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import info.free.scp.ScpApplication
import info.free.scp.data.ai.AiException
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.Analysis
import info.free.scp.data.ai.AnalysisArticle
import info.free.scp.data.ai.AnalysisProgress
import info.free.scp.data.ai.AnalysisStage
import info.free.scp.data.ai.AnalysisStore
import info.free.scp.data.ai.AnalysisTask
import info.free.scp.data.ai.ArticleAnalyst
import info.free.scp.ui.common.launchGuarded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

/** 一个题目：显示的名字和真正发给模型的要求。 */
data class AnalysisRequest(val label: String, val text: String)

internal fun AnalysisTask.toRequest() = AnalysisRequest(label, request)
internal fun questionRequest(text: String) = AnalysisRequest(text.trim(), "回答读者的问题，2 到 8 条，不需要时不写小标题。问题：${text.trim()}")

@Immutable
data class AnalysisUiState(
    /** 文中提到几篇别的文章；还在整理时为 null。 */
    val related: Int? = null,
    val length: Int = 0,
    /** 文章分成多页，[length] 和 [related] 只是当前这一页的。 */
    val paged: Boolean = false,
    val items: List<Analysis> = emptyList(),
    val running: Running? = null,
    val failure: Failure? = null
) {
    @Immutable
    data class Running(val label: String, val progress: AnalysisProgress)
    data class Failure(val request: AnalysisRequest, val message: String)
}

class AnalysisViewModel internal constructor(
    private val analyst: ArticleAnalyst = ArticleAnalyst(),
    private val store: AnalysisStore = analysisStore()
) : ViewModel() {
    private val mutableState = MutableStateFlow(AnalysisUiState())
    val state = mutableState.asStateFlow()

    private var prepared: AnalysisArticle? = null
    private var work: Job? = null

    /** 打开面板时调用；同一篇只整理一次。 */
    fun prepare(article: AnalysisArticle) {
        if (prepared == article) return
        prepared = article
        // 整理失败不影响提问，只是看不到提到了几篇
        launchGuarded({ mutableState.update { state -> state.copy(related = state.related ?: 0) } }) {
            val related = analyst.related(article).size
            val paged = analyst.isPaged(article)
            val length = withContext(Dispatchers.Default) { analyst.length(article) }
            val saved = store.load(article.link)
            mutableState.update { state -> state.copy(related = related, length = length, paged = paged, items = saved.ifEmpty { state.items }) }
        }
    }

    fun ask(request: AnalysisRequest) {
        val article = prepared ?: return
        if (work?.isActive == true) return
        val config = AiSettings.state.value
        mutableState.update {
            it.copy(failure = null, running = AnalysisUiState.Running(request.label, AnalysisProgress(AnalysisStage.PICKING)))
        }
        val fail = { reason: String -> mutableState.update { it.copy(failure = AnalysisUiState.Failure(request, reason)) } }
        work = launchGuarded({ fail("分析时出错，可以重试：${it.message ?: it.javaClass.simpleName}") }) {
            try {
                val result = analyst.analyse(config, article, request.label, request.text, state.value.items) { progress ->
                    mutableState.update { it.copy(running = it.running?.copy(progress = progress)) }
                }
                mutableState.update { it.copy(items = it.items + result) }
                store.save(article.link, state.value.items)
            } catch (failure: AiException) {
                fail(failure.message.orEmpty())
            } finally {
                mutableState.update { it.copy(running = null) }
            }
        }
    }

    fun stop() {
        work?.cancel()
    }

    fun remove(item: Analysis) {
        val article = prepared ?: return
        mutableState.update { it.copy(items = it.items - item) }
        launchGuarded { store.save(article.link, state.value.items) }
    }
}

internal fun analysisStore() = AnalysisStore(File(ScpApplication.context.filesDir, "ai"))
