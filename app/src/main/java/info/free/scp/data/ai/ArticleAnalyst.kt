package info.free.scp.data.ai

import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.data.detail.DetailReadResult
import info.free.scp.data.detail.DetailRepository
import info.free.scp.data.detail.fileKey
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

enum class AnalysisStage(val label: String) {
    PAGES("正在读取本文的各页"), PICKING("正在挑选相关文章"), READING("正在读取相关文章"), THINKING("正在思考"), WRITING("正在写"), CHECKING("正在逐条核对引文")
}

/** 正在读的这一篇。 */
data class AnalysisArticle(val link: String, val title: String, val html: String)

/** [read] 是已经读了几篇相关文章。 */
data class AnalysisProgress(val stage: AnalysisStage, val sections: List<Section> = emptyList(), val read: Int = 0)

/** 一次分析要用的全部资料，以及它们是怎么来的。[pages] 是读到的本文页数。 */
data class Material(val docs: List<SourceDoc>, val pages: Int, val picked: List<Picked>, val usage: AiUsage, val notes: List<String>)

/** 挑选资料、提问、核对，一次分析的全过程。 */
class ArticleAnalyst internal constructor(
    private val client: AiClient = AiClient(),
    private val candidates: suspend (String, String) -> List<RelatedDoc> = RelatedPicker::candidates,
    private val catalogued: suspend (String) -> List<String> = CatalogRepository::pagesOf,
    private val load: suspend (String) -> String? = {
        when (val result = DetailRepository.load(it)) {
            is DetailReadResult.Hit -> result.html
            DetailReadResult.Missing, DetailReadResult.NotFound -> "" // 确实没有内容，和没取到不同
            DetailReadResult.Failed -> null
        }
    }
) {
    suspend fun related(article: AnalysisArticle): List<RelatedDoc> = candidates(article.link, article.html)

    /** 不联网能看出来的分页情况。 */
    suspend fun isPaged(article: AnalysisArticle): Boolean = withContext(Dispatchers.Default) {
        val base = ArticlePages.base(article.link)
        base != normalizeLink(article.link) || otherPages(article.html, base).isNotEmpty()
    }

    private suspend fun otherPages(html: String, base: String): List<String> =
        catalogued(base).filter { ArticlePages.base(it) == base } + ArticlePages.linked(html, base)

    /**
     * 从任意一页出发找齐整篇文章，按页码排列。很多文章每页只链接到下一页，目录里的记录也偶有遗漏，
     * 所以两样都用，并且顺着新读到的页继续找。有的页换个网址内容相同，只留一份。
     */
    private suspend fun whole(link: String, html: String, onMissing: (ArticlePage) -> Unit): List<ArticlePage> = withContext(Dispatchers.Default) {
        val base = ArticlePages.base(link)
        val expected = otherPages(html, base)
        val found = arrayListOf(ArticlePage(normalizeLink(link), html))
        val seen = hashSetOf(found.single().link)
        val texts = hashSetOf(textOf(html))
        val failed = ArrayList<ArticlePage>()
        var next = expected + base
        while (true) {
            val (pages, lost) = fetch(next.filter(seen::add)).partition { !it.second.isNullOrEmpty() }
            // 最后一页有时还留着“下一页”，点过去是空的，不算没取到
            lost.filter { it.second == null || it.first in expected }.mapTo(failed) { ArticlePage(it.first, "") }
            val fresh = pages.map { ArticlePage(it.first, it.second.orEmpty()) }.filter { texts.add(textOf(it.html)) }
            if (fresh.isEmpty()) break
            found += fresh
            next = fresh.flatMap { ArticlePages.linked(it.html, base) }
        }
        failed.filter { page -> found.none { it.number == page.number } }.forEach(onMissing)
        found.sortedBy { it.number }
    }

    private fun textOf(html: String): String = SourceText.paragraphs(html).joinToString("\n").ifEmpty { html }

    private suspend fun fetch(links: List<String>): List<Pair<String, String?>> = coroutineScope {
        val gate = Semaphore(PARALLEL)
        links.map { link -> async { link to gate.withPermit { load(link) } } }.awaitAll()
    }

    fun length(article: AnalysisArticle): Int = SourceText.paragraphs(article.html).sumOf { it.length }

    /**
     * 本文和挑中的文章都读入全部分页。相关文章由模型按 [request] 挑选，篇数没有规定：浅度只问一轮，深度在读过的文章里接着找，
     * 直到模型说够了，资料达到模型一次能读的长度，或者到了用户自己设的上限。放不下的文章不下载。
     */
    private suspend fun gather(config: AiConfig, article: AnalysisArticle, request: String, budget: AnalysisBudget, onProgress: (AnalysisProgress) -> Unit): Material {
        val docs = ArrayList<SourceDoc>()
        val picked = ArrayList<Picked>()
        val missing = ArrayList<String>()
        val notes = LinkedHashSet<String>()
        var usage = AiUsage()

        /** 放不下时返回 false。正在读的这一页总要放进去，哪怕只有开头。 */
        fun add(link: String, title: String, html: String, page: Boolean = false): Boolean {
            val first = docs.isEmpty()
            val room = if (first) budget.room.coerceAtLeast(AnalysisBudget.LEAST_MAIN) else budget.room
            val doc = source(docs.size, link, title, html, room, page, first)
            if (doc.paragraphs.isEmpty() && !first) return false
            budget.add(doc.paragraphs.sumOf(::cost))
            docs += doc
            return true
        }

        suspend fun pick(from: List<RelatedDoc>): List<Pair<RelatedDoc, String>> {
            if (from.isEmpty()) return emptyList()
            val left = budget.articlesLeft(picked.size)
            val stop = when {
                budget.full -> "资料已经达到${budget.reason}，没有再${if (picked.isEmpty()) "找相关文章" else "往下找"}"
                left == 0 -> "已经参考了你设的上限 ${config.limits.articles} 篇相关文章，没有再往下找"
                !budget.canAsk() -> "请求次数到了你设的上限（${config.limits.requests} 次），没有再挑选相关文章"
                else -> null
            }
            if (stop != null) {
                notes += stop
                return emptyList()
            }
            onProgress(AnalysisProgress(AnalysisStage.PICKING, read = picked.size))
            var space = budget.pickSpace
            val offered = from.takeWhile { doc -> (space > 0).also { space -= Tokens.of(RelatedPicker.describe(doc)) } }
            if (offered.size < from.size) notes += "文中提到的文章太多，只从提到最多的 ${offered.size} 篇里挑选"
            val prompt = RelatedPicker.prompt(article.title, request, offered, config.reach, picked.map { it.title }, left.takeIf { config.limits.articles != null })
            val reply = client.complete(config, Effort.LOW, prompt)
            usage += reply.usage
            budget.spend(reply.usage)
            return RelatedPicker.parse(reply.text, offered)?.take(left) ?: emptyList<Pair<RelatedDoc, String>>().also { notes += "模型没有按格式挑选相关文章" }
        }

        fun titled(title: String, page: ArticlePage, all: List<ArticlePage>) = if (all.size > 1) "$title（第 ${page.number} 页）" else title

        val self = normalizeLink(article.link)
        if (isPaged(article)) onProgress(AnalysisProgress(AnalysisStage.PAGES))
        val pages = whole(self, article.html) { missing += "本文第 ${it.number} 页" }
        if (pages.all { SourceText.paragraphs(it.html).isEmpty() }) {
            throw AiException("这篇文章的正文里没有文字，可能只有图片，没法分析")
        }
        // 正在读的这一页编号总是 A，其余按页码顺序
        add(self, titled(article.title, pages.first { it.link == self }, pages), article.html)
        val cut = pages.filter { it.link != self }.filterNot { add(it.link, "本文第 ${it.number} 页", it.html, page = true) }
        if (cut.isNotEmpty()) notes += "本文超过了${budget.reason}，没有读：第 ${cut.joinToString("、") { "${it.number}" }} 页"
        val own = docs.size
        budget.startRelated()

        var pool = candidates(self, pages.joinToString("") { it.html })
        val seen = hashSetOf(ArticlePages.base(self))
        var layer = 1
        while (true) {
            // 问过没挑的不再问
            val chosen = pick(pool.filter { seen.add(it.link) })
            if (chosen.isNotEmpty()) onProgress(AnalysisProgress(AnalysisStage.READING, read = picked.size))
            val fresh = ArrayList<Pair<RelatedDoc, String>>()
            val left = ArrayList<String>()
            for (batch in chosen.chunked(PARALLEL)) {
                // 已经放不下了就不用再下载
                val loaded = if (budget.full) emptyMap() else fetch(batch.map { it.first.link }).toMap()
                for ((doc, reason) in batch) {
                    if (budget.full) {
                        left += doc.title
                        continue
                    }
                    val html = loaded[doc.link]
                    if (html.isNullOrEmpty()) {
                        missing += doc.title
                        continue
                    }
                    val all = whole(doc.link, html) { missing += "${doc.title}（第 ${it.number} 页）" }
                    val unread = all.filterNot { add(it.link, titled(doc.title, it, all), it.html) }
                    if (unread.size < all.size) picked += Picked(doc.link, doc.title, reason)
                    unread.mapTo(left) { titled(doc.title, it, all) }
                    fresh += doc to all.joinToString("") { it.html }
                    onProgress(AnalysisProgress(AnalysisStage.READING, read = picked.size))
                }
            }
            if (left.isNotEmpty()) notes += "资料已经达到${budget.reason}，没有读：${left.joinToString("、")}"
            if (!config.reach.follow || fresh.isEmpty()) break
            val next = fresh.flatMap { (doc, html) -> candidates(doc.link, html) }.filter { it.link !in seen }
            if (next.isEmpty()) break
            if (!budget.canGoDeeper(layer++)) {
                notes += "已经找到你设的第 ${config.limits.depth} 层，没有再往下找"
                break
            }
            pool = next.groupBy { it.link }.values.map { same ->
                same.first().copy(count = same.sumOf { it.count }, contexts = same.flatMap { it.contexts }.take(2))
            }.sortedByDescending { it.count }
        }
        if (missing.isNotEmpty()) notes += "没能取到：${missing.joinToString("、")}"
        docs.filter { it.shortened }.takeIf { it.isNotEmpty() }?.let { long ->
            notes += "篇幅超过${budget.reason}，只用了开头部分：${long.joinToString("、") { it.title }}"
        }
        return Material(docs, own, picked, usage, notes.toList())
    }

    /** 每段前面还有段号和换行。 */
    private fun cost(paragraph: String): Int = Tokens.of(paragraph) + PARAGRAPH_EXTRA

    private fun source(index: Int, link: String, title: String, html: String, limit: Int, page: Boolean, force: Boolean): SourceDoc {
        val all = SourceText.paragraphs(html)
        var room = limit
        val kept = all.takeWhile { paragraph ->
            room -= cost(paragraph)
            room >= 0
        }
        // 整篇只有一大段时，截取这一段的开头，总比一个字都不给好
        val shown = if (kept.isEmpty() && force && all.isNotEmpty()) listOf(Tokens.head(all[0], limit - PARAGRAPH_EXTRA)) else kept
        return SourceDoc(AnalysisFormat.letter(index), link, title, shown, shown != all, page)
    }

    suspend fun analyse(
        config: AiConfig,
        article: AnalysisArticle,
        label: String,
        request: String,
        history: List<Analysis>,
        onProgress: (AnalysisProgress) -> Unit
    ): Analysis = withContext(Dispatchers.Default) {
        val turns = history.takeLast(MOST_TURNS).map { AiTurn(it.question, AnalysisFormat.replay(it)) }
        val asked = "$request\n${config.reach.writing}"
        val budget = AnalysisBudget(config, Tokens.of(AnalysisFormat.SYSTEM) + Tokens.of(asked) + turns.sumOf { Tokens.of(it.question) + Tokens.of(it.answer) })
        val material = gather(config, article, request, budget, onProgress)
        val docs = material.docs
        val library = SourceLibrary(docs)
        val level = config.level(config.analysisEffort)
        val read = material.picked.size
        onProgress(AnalysisProgress(AnalysisStage.THINKING, read = read))
        val prompt = AiPrompt(AnalysisFormat.SYSTEM, AnalysisFormat.material(docs), asked, turns)
        val reply = write(config, prompt, library) { onProgress(AnalysisProgress(AnalysisStage.WRITING, passed(it), read)) }
        // 边收边显示的只是预览，收完之后从头完整核对一遍
        val sections = AnswerReader(library).read(reply.text, complete = true)
        if (sections.isEmpty()) throw AiException("模型没有按要求的格式回答，可以重试或换一个模型")
        onProgress(AnalysisProgress(AnalysisStage.WRITING, passed(sections), read))
        var usage = material.usage + reply.usage
        var verdicts = emptyMap<Claim, String?>()
        var rechecked = false
        val pending = sections.flatMap { it.claims }.filter { it.problem == null && it.kind != ClaimKind.ABSENT }.distinct()
        var note = listOfNotNull(
            "回答太长，没有写完".takeIf { reply.truncated },
            when (reply.effort) {
                level -> null
                null -> "这个模型不能调节思考强度"
                else -> "这个模型不支持“${Effort.label(level.orEmpty())}”，按“${Effort.label(reply.effort)}”思考"
            }
        ) + material.notes
        val checker = config.checking()
        if (config.recheck && pending.isNotEmpty() && checker == null) note = note + "没有做第二次核对：还没有选好核对用的模型"
        if (config.recheck && pending.isNotEmpty() && checker != null) {
            onProgress(AnalysisProgress(AnalysisStage.CHECKING, passed(sections), read))
            try {
                val check = client.complete(checker, config.check?.effort ?: Effort.LOW, AiPrompt(AnalysisFormat.CHECK_SYSTEM, AnalysisFormat.checkMaterial(pending), "请逐条核对，共 ${pending.size} 条。"))
                usage += check.usage
                val found = AnalysisFormat.verdicts(check.text, pending.size)
                verdicts = pending.withIndex().filter { it.index in found }.associate { (index, claim) -> claim to found[index] }
                rechecked = pending.indices.all { it in found }
                if (!rechecked) {
                    note = note + ("有 ${pending.size - verdicts.size} 条没有得到第二次核对的结果" + if (check.truncated) "，核对的回答没有写完" else "")
                }
            } catch (failure: AiException) {
                // 回答已经拿到了，核对失败不应该让它白费
                note = note + "第二次核对没有完成：${failure.message?.lineSequence()?.first()}"
            }
        }
        // 整个核对都没做成时在说明里写一次就够了，只有部分缺结果时才逐条标明
        val unchecked = if (rechecked || verdicts.isEmpty()) emptySet() else pending.filterTo(HashSet()) { it !in verdicts }
        val (kept, rejected) = AnalysisFormat.split(sections, verdicts, unchecked)
        Analysis(
            label, kept, rejected, docs.map { it.title }, config.current.model, rechecked,
            usage.input, usage.output, note.joinToString("；").ifEmpty { null }, material.picked,
            checker?.current?.model?.takeIf { verdicts.isNotEmpty() }, material.pages
        )
    }

    /** 收到的文字交给另一个协程解析，网络线程不等它；来不及处理的中间状态直接跳过。 */
    private suspend fun write(config: AiConfig, prompt: AiPrompt, library: SourceLibrary, onSections: (List<Section>) -> Unit): AiReply = coroutineScope {
        val received = MutableStateFlow("")
        val preview = launch {
            val reader = AnswerReader(library)
            var shown = emptyList<Section>()
            received.collect { text ->
                val sections = reader.read(text)
                if (sections != shown) {
                    shown = sections
                    onSections(sections)
                }
                delay(REFRESH)
            }
        }
        // 解析和最后的完整核对共用 library，要等它停下来
        client.complete(config, config.analysisEffort, prompt) { received.value = it }.also { preview.cancelAndJoin() }
    }

    private fun passed(sections: List<Section>) = AnalysisFormat.split(sections, emptyMap()).first

    private companion object {
        const val MOST_TURNS = 4
        const val PARALLEL = 3
        const val PARAGRAPH_EXTRA = 5

        /** 回答每隔多久刷新一次，毫秒。 */
        const val REFRESH = 120L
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
                // 先写到旁边再换过来，写到一半断电也不会丢掉以前的记录
                val fresh = File(directory, "${file(link).name}.new")
                fresh.writeText(json.encodeToString(Saved(link, items)))
                if (!fresh.renameTo(file(link))) fresh.delete()
            }
        } catch (_: IOException) {
            // 存不下时这次的结果仍然在界面上，只是下次要重新分析
        }
    }

    suspend fun count(): Int = withContext(Dispatchers.IO) { directory.list { _, name -> name.endsWith(".json") }?.size ?: 0 }

    suspend fun clear() = withContext(Dispatchers.IO) { directory.listFiles().orEmpty().forEach { it.delete() } }

    private fun file(link: String) = File(directory, "${fileKey(link)}.json")
}
