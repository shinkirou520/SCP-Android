package info.free.scp.data.ai

import info.free.scp.data.detail.DetailReadResult
import info.free.scp.data.detail.DetailRepository
import info.free.scp.data.detail.fileKey
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

enum class AnalysisStage(val label: String) {
    PICKING("正在挑选相关文章"), READING("正在读取相关文章"), THINKING("正在思考"), WRITING("正在写"), CHECKING("正在逐条核对引文")
}

/** 正在读的这一篇。 */
data class AnalysisArticle(val link: String, val title: String, val html: String)

/** 一次分析要用的全部资料，以及它们是怎么来的。 */
data class Material(
    val docs: List<SourceDoc>,
    val picked: List<Picked> = emptyList(),
    val missing: List<String> = emptyList(),
    val usage: AiUsage = AiUsage(),
    val note: String? = null
)

/** 挑选资料、提问、核对，一次分析的全过程。 */
class ArticleAnalyst internal constructor(
    private val client: AiClient = AiClient(),
    private val candidates: suspend (String, String) -> List<RelatedDoc> = RelatedPicker::candidates,
    private val load: suspend (String) -> String? = { (DetailRepository.load(it) as? DetailReadResult.Hit)?.html }
) {
    suspend fun related(article: AnalysisArticle): List<RelatedDoc> = candidates(article.link, article.html)

    fun length(article: AnalysisArticle): Int = SourceText.paragraphs(article.html).sumOf { it.length }

    /** 后续分页全部读入，其余由模型按 [request] 挑选；深度再从挑中的文章里往下找一层。 */
    suspend fun gather(config: AiConfig, article: AnalysisArticle, request: String, onStage: (AnalysisStage) -> Unit): Material {
        val reach = config.reach
        val missing = ArrayList<String>()
        var usage = AiUsage()
        var note: String? = null
        val first = related(article)
        val pages = loadAll(first.filter { it.page }.take(MOST_PAGES), missing, onStage)
        // 后面几页里提到的文章也是候选
        val pool = if (pages.isEmpty()) first else candidates(article.link, article.html + pages.joinToString("") { it.second })

        suspend fun pick(from: List<RelatedDoc>, limit: Int): List<Pair<RelatedDoc, String>> {
            if (from.isEmpty() || limit == 0) return emptyList()
            onStage(AnalysisStage.PICKING)
            val reply = client.complete(config, Effort.LOW, RelatedPicker.prompt(article.title, request, from, limit))
            usage += reply.usage
            return RelatedPicker.parse(reply.text, from, limit) ?: emptyList<Pair<RelatedDoc, String>>().also { note = "模型没有按格式挑选相关文章" }
        }

        val chosen = pick(pool.filter { !it.page }, reach.direct)
        val near = loadAll(chosen.map { it.first }, missing, onStage)
        var further = emptyList<Pair<RelatedDoc, String>>()
        var far = emptyList<Pair<RelatedDoc, String>>()
        if (near.isNotEmpty() && reach.further > 0) {
            // 第一轮看过没挑的不再问
            val seen = pool.mapTo(HashSet()) { it.link } + normalizeLink(article.link)
            val next = near.flatMap { (doc, html) -> candidates(doc.link, html) }.filter { !it.page && it.link !in seen }
                .groupBy { it.link }.values.map { same -> same.first().copy(count = same.sumOf { it.count }, contexts = same.flatMap { it.contexts }.take(2)) }
                .sortedByDescending { it.count }.take(MOST_FURTHER)
            further = pick(next, reach.further)
            far = loadAll(further.map { it.first }, missing, onStage)
        }
        val loaded = pages.map { Triple(it.first, it.second, MAIN_LIMIT) } + (near + far).map { Triple(it.first, it.second, LINKED_LIMIT) }
        val docs = withContext(Dispatchers.Default) {
            listOf(source('A', article.link, article.title, article.html, MAIN_LIMIT)) +
                loaded.mapIndexed { index, (doc, html, limit) -> source('B' + index, doc.link, doc.title, html, limit) }
        }
        val got = docs.mapTo(HashSet()) { it.link }
        return Material(docs, (chosen + further).filter { it.first.link in got }.map { (doc, reason) -> Picked(doc.link, doc.title, reason) }, missing, usage, note)
    }

    private suspend fun loadAll(docs: List<RelatedDoc>, missing: MutableList<String>, onStage: (AnalysisStage) -> Unit): List<Pair<RelatedDoc, String>> {
        if (docs.isEmpty()) return emptyList()
        onStage(AnalysisStage.READING)
        val gate = Semaphore(3)
        val found = coroutineScope { docs.map { doc -> async { doc to gate.withPermit { load(doc.link) } } }.awaitAll() }
        found.filter { it.second == null }.mapTo(missing) { it.first.title }
        return found.mapNotNull { (doc, html) -> html?.let { doc to it } }
    }

    private fun source(letter: Char, link: String, title: String, html: String, limit: Int): SourceDoc {
        val all = SourceText.paragraphs(html)
        var room = limit
        val kept = all.takeWhile { paragraph -> (room > 0).also { room -= paragraph.length } }
        return SourceDoc(letter, link, title, kept, kept.size < all.size)
    }

    suspend fun analyse(
        config: AiConfig,
        article: AnalysisArticle,
        label: String,
        request: String,
        history: List<Analysis>,
        onProgress: (AnalysisStage, List<Section>) -> Unit
    ): Analysis {
        if (length(article) == 0) throw AiException("这篇文章的正文里没有文字，可能只有图片，没法分析")
        val material = gather(config, article, request) { onProgress(it, emptyList()) }
        val docs = material.docs
        val level = config.level(config.analysisEffort)
        onProgress(AnalysisStage.THINKING, emptyList())
        val prompt = AiPrompt(
            AnalysisFormat.SYSTEM, AnalysisFormat.material(docs), request,
            history.takeLast(MOST_TURNS).map { AiTurn(it.question, AnalysisFormat.replay(it)) }
        )
        val reply = client.complete(config, config.analysisEffort, prompt) { partial ->
            onProgress(AnalysisStage.WRITING, passed(AnalysisFormat.parse(partial, docs, complete = false)))
        }
        val sections = withContext(Dispatchers.Default) { AnalysisFormat.parse(reply.text, docs) }
        if (sections.isEmpty()) throw AiException("模型没有按要求的格式回答，可以重试或换一个模型")
        var usage = material.usage + reply.usage
        var verdicts = emptyMap<Claim, String?>()
        var rechecked = false
        val pending = sections.flatMap { it.claims }.filter { it.problem == null && it.kind != ClaimKind.ABSENT }.distinct()
        var note = listOfNotNull(
            "回答太长，没有写完".takeIf { reply.truncated },
            material.note,
            material.missing.takeIf { it.isNotEmpty() }?.let { "没能取到：${it.joinToString("、")}" },
            docs.filter { it.shortened }.takeIf { it.isNotEmpty() }?.let { long -> "篇幅过长，只用了开头部分：${long.joinToString("、") { it.title }}" },
            when (reply.effort) {
                level -> null
                null -> "这个模型不能调节思考强度"
                else -> "这个模型不支持“${Effort.label(level.orEmpty())}”，按“${Effort.label(reply.effort)}”思考"
            }
        )
        if (config.recheck && pending.isNotEmpty()) {
            onProgress(AnalysisStage.CHECKING, passed(sections))
            try {
                val check = client.complete(config, Effort.LOW, AiPrompt(AnalysisFormat.CHECK_SYSTEM, AnalysisFormat.checkMaterial(pending), "请逐条核对，共 ${pending.size} 条。"))
                usage += check.usage
                val found = AnalysisFormat.verdicts(check.text)
                verdicts = pending.withIndex().filter { it.index in found }.associate { (index, claim) -> claim to found[index] }
                rechecked = found.size >= pending.size
                if (!rechecked) note = note + "有 ${pending.size - verdicts.size} 条没有得到第二次核对的结果"
            } catch (failure: AiException) {
                // 回答已经拿到了，核对失败不应该让它白费
                note = note + "第二次核对没有完成：${failure.message?.lineSequence()?.first()}"
            }
        }
        val (kept, rejected) = AnalysisFormat.split(sections, verdicts)
        return Analysis(
            label, kept, rejected, docs.map { it.title }, config.current.model, rechecked,
            usage.input, usage.output, note.joinToString("；").ifEmpty { null }, material.picked
        )
    }

    private fun passed(sections: List<Section>) = AnalysisFormat.split(sections, emptyMap()).first

    companion object {
        /** 正文再长也远在各家的上下文之内；这个上限只防异常页面。 */
        private const val MAIN_LIMIT = 400_000
        private const val LINKED_LIMIT = 30_000
        private const val MOST_PAGES = 8
        private const val MOST_FURTHER = 40
        private const val MOST_TURNS = 4
    }
}

/** 每篇文章的分析记录，存在应用私有目录，再打开时不用重新花钱。 */
class AnalysisStore(private val directory: File) {
    @Serializable
    private data class Saved(val link: String, val items: List<Analysis>)

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(link: String): List<Analysis> = withContext(Dispatchers.IO) {
        try {
            json.decodeFromString<Saved>(file(link).readText()).items
        } catch (_: IOException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    suspend fun save(link: String, items: List<Analysis>) = withContext(Dispatchers.IO) {
        try {
            if (items.isEmpty()) file(link).delete()
            else {
                directory.mkdirs()
                file(link).writeText(json.encodeToString(Saved(link, items)))
            }
        } catch (_: IOException) {
            // 存不下时这次的结果仍然在界面上，只是下次要重新分析
        }
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) { directory.list()?.size ?: 0 }

    suspend fun clear() = withContext(Dispatchers.IO) { directory.listFiles().orEmpty().forEach { it.delete() } }

    private fun file(link: String) = File(directory, "${fileKey(link)}.json")
}
