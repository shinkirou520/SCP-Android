package info.free.scp.ui.reader

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import info.free.scp.ScpApplication
import info.free.scp.data.ai.AiException
import info.free.scp.data.ai.AiSettings
import info.free.scp.data.ai.Analysis
import info.free.scp.data.ai.AnalysisStage
import info.free.scp.data.ai.AnalysisStore
import info.free.scp.data.ai.AnalysisTask
import info.free.scp.data.ai.ArticleAnalyst
import info.free.scp.data.ai.RelatedDoc
import info.free.scp.data.ai.Section
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** 一个题目：显示的名字和真正发给模型的要求。 */
data class AnalysisRequest(val label: String, val text: String)

internal fun AnalysisTask.toRequest() = AnalysisRequest(label, request)
internal fun questionRequest(text: String) = AnalysisRequest(text.trim(), "回答读者的问题，2 到 8 条，不需要时不写小标题。问题：${text.trim()}")

@Immutable
data class AnalysisUiState(
    /** 还在整理时为 null。 */
    val related: List<RelatedDoc>? = null,
    val chosen: Set<String> = emptySet(),
    val length: Int = 0,
    val items: List<Analysis> = emptyList(),
    val running: Running? = null,
    val failure: Failure? = null
) {
    @Immutable
    data class Running(val label: String, val stage: AnalysisStage, val sections: List<Section> = emptyList())
    data class Failure(val request: AnalysisRequest, val message: String)
}

/** 正在读的这一篇。 */
data class AnalysisArticle(val link: String, val title: String, val html: String)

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
        viewModelScope.launch {
            val related = analyst.related(article.link, article.html)
            val length = analyst.documents(article.link, article.title, article.html, emptyList()).single().length
            val saved = store.load(article.link)
            mutableState.update { state ->
                state.copy(
                    related = related, length = length, items = saved.ifEmpty { state.items },
                    chosen = related.take(AiSettings.state.value.linkedDocs).map { it.link }.toSet()
                )
            }
        }
    }

    fun choose(link: String, chosen: Boolean) = mutableState.update { state ->
        if (chosen && state.chosen.size >= ArticleAnalyst.MOST_LINKED) state
        else state.copy(chosen = if (chosen) state.chosen + link else state.chosen - link)
    }

    fun ask(request: AnalysisRequest) {
        val article = prepared ?: return
        if (work?.isActive == true) return
        val config = AiSettings.state.value
        mutableState.update {
            it.copy(failure = null, running = AnalysisUiState.Running(request.label, AnalysisStage.READING))
        }
        work = viewModelScope.launch {
            try {
                val chosen = state.value.related.orEmpty().filter { it.link in state.value.chosen }
                val docs = analyst.documents(article.link, article.title, article.html, chosen)
                val missing = chosen.filter { doc -> docs.none { it.link == doc.link } }.map { it.title }
                val result = analyst.analyse(config, docs, request.label, request.text, state.value.items, missing) { stage, sections ->
                    mutableState.update { it.copy(running = it.running?.copy(stage = stage, sections = sections)) }
                }
                mutableState.update { it.copy(items = it.items + result) }
                store.save(article.link, state.value.items)
            } catch (failure: AiException) {
                mutableState.update { it.copy(failure = AnalysisUiState.Failure(request, failure.message.orEmpty())) }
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
        viewModelScope.launch { store.save(article.link, state.value.items) }
    }
}

internal fun analysisStore() = AnalysisStore(File(ScpApplication.context.filesDir, "ai"))
