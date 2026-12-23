package info.free.scp.data.ai

import info.free.scp.data.catalog.CatalogRepository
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

/** 可以附上的相关文章。 */
data class RelatedDoc(val link: String, val title: String, val count: Int)

enum class AnalysisStage(val label: String) {
    READING("正在读取相关文章"), THINKING("正在思考"), WRITING("正在写"), CHECKING("正在逐条核对引文")
}

/** 准备资料、提问、核对，一次分析的全过程。 */
class ArticleAnalyst internal constructor(
    private val client: AiClient = AiClient(),
    private val load: suspend (String) -> String? = { (DetailRepository.load(it) as? DetailReadResult.Hit)?.html }
) {
    /** 目录里有的才算相关文章；自己的分页（`/scp-6000/offset/1`）目录里没有，也算。 */
    suspend fun related(link: String, html: String): List<RelatedDoc> = withContext(Dispatchers.Default) {
        val mentions = SourceText.mentions(html, link).take(MOST_MENTIONS)
        val own = normalizeLink(link) + "/"
        val known = CatalogRepository.byLinks(mentions.map { it.link }).associateBy { it.link }
        mentions.mapNotNull { mention ->
            val page = mention.link.takeIf { it.startsWith(own) }?.substringAfter("/offset/", "")?.toIntOrNull()
            val title = if (page != null) "本文第 ${page + 1} 页" else known[mention.link]?.title ?: return@mapNotNull null
            RelatedDoc(mention.link, title, mention.count)
            // 同一篇的后续分页比别的文章更要紧
        }.sortedByDescending { it.link.startsWith(own) }
    }

    suspend fun documents(link: String, title: String, html: String, chosen: List<RelatedDoc>): List<SourceDoc> = coroutineScope {
        val gate = Semaphore(3)
        val linked = chosen.take(MOST_LINKED).map { doc ->
            async { gate.withPermit { doc to load(doc.link) } }
        }.awaitAll().mapNotNull { (doc, body) -> body?.let { doc to it } }
        withContext(Dispatchers.Default) {
            listOf(source('A', link, title, html, MAIN_LIMIT)) +
                linked.mapIndexed { index, (doc, body) -> source('B' + index, doc.link, doc.title, body, LINKED_LIMIT) }
        }
    }

    private fun source(letter: Char, link: String, title: String, html: String, limit: Int): SourceDoc {
        val all = SourceText.paragraphs(html)
        var room = limit
        val kept = all.takeWhile { paragraph -> (room > 0).also { room -= paragraph.length } }
        return SourceDoc(letter, link, title, kept, kept.size < all.size)
    }

    suspend fun analyse(
        config: AiConfig,
        docs: List<SourceDoc>,
        label: String,
        request: String,
        history: List<Analysis>,
        missing: List<String>,
        onProgress: (AnalysisStage, List<Section>) -> Unit
    ): Analysis {
        if (docs.first().paragraphs.isEmpty()) throw AiException("这篇文章的正文里没有文字，可能只有图片，没法分析")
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
        var usage = reply.usage
        var verdicts = emptyMap<Claim, String?>()
        var rechecked = false
        val pending = sections.flatMap { it.claims }.filter { it.problem == null && it.kind != ClaimKind.ABSENT }.distinct()
        var note = listOfNotNull(
            "回答太长，没有写完".takeIf { reply.truncated },
            missing.takeIf { it.isNotEmpty() }?.let { "没能取到：${it.joinToString("、")}" },
            docs.filter { it.shortened }.takeIf { it.isNotEmpty() }?.let { long -> "篇幅过长，只用了开头部分：${long.joinToString("、") { it.title }}" },
            when (reply.effort) {
                config.analysisEffort -> null
                null -> "这个模型不能调节思考强度"
                else -> "这个模型不支持“${config.analysisEffort.label}”，按“${reply.effort.label}”思考"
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
            usage.input, usage.output, note.joinToString("；").ifEmpty { null }
        )
    }

    private fun passed(sections: List<Section>) = AnalysisFormat.split(sections, emptyMap()).first

    companion object {
        /** 正文再长也远在各家的上下文之内；这个上限只防异常页面。 */
        private const val MAIN_LIMIT = 400_000
        private const val LINKED_LIMIT = 30_000
        const val MOST_LINKED = 12
        private const val MOST_MENTIONS = 60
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
