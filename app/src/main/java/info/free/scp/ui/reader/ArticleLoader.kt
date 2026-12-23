package info.free.scp.ui.reader

import android.util.LruCache
import info.free.scp.ScpApplication
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.CatalogRepository
import info.free.scp.data.detail.DetailReadResult
import info.free.scp.data.detail.DetailRepository
import info.free.scp.data.detail.fileKey
import info.free.scp.data.detail.parseTags
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal class LoadedArticle(
    val entry: CatalogEntry?,
    val result: DetailReadResult,
    val tags: List<String>,
    val previous: CatalogEntry?,
    val next: CatalogEntry?
)

/** 取一篇文章和它的上下篇，并把正文处理成可以直接显示的样子。最近几篇留在内存里，预取的下一篇也放在这里。 */
internal object ArticleLoader {
    private val articles = LruCache<String, LoadedArticle>(6)
    private val bodies = object : LruCache<String, String>(6_000_000) {
        override fun sizeOf(key: String, value: String) = value.length + 1
    }

    fun peek(link: String): LoadedArticle? = articles.get(normalizeLink(link))

    suspend fun load(link: String, forceOnline: Boolean = false, onEntry: (CatalogEntry?) -> Unit = {}): LoadedArticle = coroutineScope {
        val entry = async { CatalogRepository.byLink(link) }
        val body = async { if (forceOnline) DetailRepository.loadOnline(link) else DetailRepository.load(link) }
        val tags = async { CatalogRepository.tagsOf(link) }
        val found = entry.await()
        val previous = async { found?.let { CatalogRepository.previous(it) } }
        val next = async { found?.let { CatalogRepository.next(it) } }
        // 目录信息先到先用，正文到了再一起排版
        onEntry(found)
        val result = body.await()
        // 新文章可能还没进目录库，标签依次从目录、正文库、网络取
        val shownTags = tags.await()
            .ifEmpty { parseTags((result as? DetailReadResult.Hit)?.tags) }
            .ifEmpty { if (found == null && result is DetailReadResult.Hit) DetailRepository.loadOnlineTags(link) else emptyList() }
        LoadedArticle(found, result, shownTags, previous.await(), next.await()).also {
            if (result is DetailReadResult.Hit) articles.put(normalizeLink(link), it)
        }
    }

    /** 处理好的正文：繁简转换、图片属性、https。换字号、换主题、返回上一篇都直接用现成的。 */
    suspend fun body(link: String, html: String, traditional: Boolean): String {
        val key = "${normalizeLink(link)}|$traditional|${html.hashCode()}"
        return bodies.get(key) ?: withContext(Dispatchers.Default) {
            ReaderHtml.prepare(html, traditional, ImageSizes.load(link)).also { bodies.put(key, it) }
        }
    }

    suspend fun prefetch(link: String, traditional: Boolean) {
        val article = peek(link) ?: load(link)
        (article.result as? DetailReadResult.Hit)?.let { body(link, it.html, traditional) }
    }

    /** 量到新的图片尺寸后，下次打开要重新拼。 */
    internal fun forgetBody(link: String) {
        val prefix = normalizeLink(link) + "|"
        bodies.snapshot().keys.filter { it.startsWith(prefix) }.forEach(bodies::remove)
    }
}

/** 图片加载过一次就记下真实尺寸，再打开时先留好位置，正文不会跳。 */
internal object ImageSizes {
    private val directory by lazy { File(ScpApplication.context.cacheDir, "reader/sizes") }

    fun load(link: String): Map<String, Pair<Int, Int>> = try {
        val file = File(directory, fileKey(link))
        if (!file.isFile) emptyMap()
        else JSONObject(file.readText()).let { all ->
            all.keys().asSequence().associateWith { src -> all.getJSONArray(src).let { it.getInt(0) to it.getInt(1) } }
        }
    } catch (_: IOException) {
        emptyMap()
    } catch (_: JSONException) {
        emptyMap()
    }

    suspend fun save(link: String, sizes: Map<String, Pair<Int, Int>>) = withContext(Dispatchers.IO) {
        val known = load(link)
        val merged = known + sizes
        if (merged == known) return@withContext
        try {
            directory.mkdirs()
            val json = JSONObject()
            merged.forEach { (src, size) -> json.put(src, JSONArray(listOf(size.first, size.second))) }
            File(directory, fileKey(link)).writeText(json.toString())
            ArticleLoader.forgetBody(link)
        } catch (_: IOException) {
            // 只是少一次预留，下次再记
        }
    }

    /** 页面发来的 `[[src, 宽, 高], …]`。 */
    fun parse(list: JSONArray?): Map<String, Pair<Int, Int>> = buildMap {
        for (index in 0 until (list?.length() ?: 0)) {
            val row = list?.optJSONArray(index) ?: continue
            val width = row.optInt(1)
            val height = row.optInt(2)
            if (width in 1..20_000 && height in 1..20_000) put(row.optString(0), width to height)
        }
    }
}
