package info.free.scp.ui.reader

import android.text.TextUtils
import android.util.Log
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.ObjectClass
import info.free.scp.data.detail.AuthorStyle
import info.free.scp.data.detail.DetailLinkResolver
import info.free.scp.data.settings.ReaderStyle
import info.free.scp.ui.common.splitTitle
import info.free.scp.ui.theme.color
import org.json.JSONObject
import taobe.tec.jcc.JChineseConvertor

/** 文章之外、由应用补上的内容。 */
data class ReaderFrame(
    val title: String,
    val entry: CatalogEntry?,
    val tags: List<String>,
    val previous: CatalogEntry?,
    val next: CatalogEntry?
)

/** 排版和配色变量；变化时直接推给页面，不重新加载。 */
@Immutable
data class ReaderLook(val vars: Map<String, String>, val night: Boolean, val serif: Boolean) {
    fun inlineStyle() = vars.entries.joinToString(";") { "--${it.key}:${it.value}" }
    fun script() = "Reader.style(${JSONObject(vars)},$night,$serif)"
}

fun readerLook(colors: ColorScheme, style: ReaderStyle, night: Boolean, topInset: Float, bottomInset: Float) =
    ReaderLook(
        vars = mapOf(
            "bg" to colors.background.css(),
            "card" to (if (night) colors.surface else colors.surfaceContainerLowest).css(),
            "text" to colors.onBackground.css(),
            "sub" to colors.onSurfaceVariant.css(),
            "line" to colors.outlineVariant.css(),
            "accent" to colors.primary.css(),
            "accent-c" to colors.primaryContainer.css(),
            "on-accent-c" to colors.onPrimaryContainer.css(),
            "danger" to colors.error.css(),
            "fs" to "${style.fontSize}px",
            "lh" to style.lineHeight.toString(),
            "mw" to "${style.maxWidth}px",
            "top" to "${topInset.toInt()}px",
            "bottom" to "${bottomInset.toInt()}px"
        ),
        night = night,
        serif = style.serif
    )

private fun Color.css() = "#%06X".format(toArgb() and 0xFFFFFF)

internal object ReaderHtml {
    const val ASSET_PATH = "/__reader/"
    const val SCHEME = "scp-reader"

    private const val VIEWPORT = "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"

    /** 只和正文有关、比较费时的部分，结果可以缓存。 */
    fun prepare(body: String, traditional: Boolean, sizes: Map<String, Pair<Int, Int>> = emptyMap()): String =
        images(frames(secureLinks(if (traditional) toTraditional(body) else body)), sizes)

    /** [body] 是 [prepare] 的结果。[author] 不为空时用原站和作者的样式，否则用应用的统一样式。 */
    fun compose(
        body: String,
        frame: ReaderFrame,
        look: ReaderLook,
        traditional: Boolean,
        restore: Pair<Float, String>? = null,
        author: AuthorStyle? = null
    ): String {
        val text: (String) -> String = { if (traditional) toTraditional(it) else it }
        val classes = listOfNotNull("r-boot", "original".takeIf { author != null }, "night".takeIf { look.night },
            "serif".takeIf { look.serif }, "trad".takeIf { traditional })
        return buildString(body.length + 4096 + author?.blocks.orEmpty().sumOf { it.length }) {
            append("<!DOCTYPE html><html lang=\"zh\" class=\"").append(classes.joinToString(" "))
            append("\" style=\"").append(look.inlineStyle()).append("\"><head>").append(VIEWPORT)
            author?.blocks?.forEach { append("<style>").append(it).append("</style>") }
            append(sheet("frame.css"))
            if (author == null) append(sheet("reader.css"))
            append("<script src=\"").append(ASSET_PATH).append("reader.js\"></script>")
            restore?.let { (fraction, anchor) ->
                append("<script>window.__restore=").append(JSONObject(mapOf("fraction" to fraction, "anchor" to anchor)))
                append("</script>")
            }
            append("</head><body>")
            if (author == null) append(text(header(frame))).append(body)
            else {
                // 作者的 CSS 常以站点的外层结构为前提，这里搭出同样的几层
                append("<div id=\"container-wrap\"><div id=\"container\"><div id=\"content-wrap\"><div id=\"main-content\">")
                append("<div id=\"page-title\">").append(text(escape(frame.title))).append("</div>")
                append(body).append("</div></div></div></div>")
            }
            append(text(footer(frame)))
            append("</body></html>")
        }
    }

    /** 备用 WebView 空闲时先排这一小段：第一次用到中文字体和样式表比较慢，提前做掉，打开文章时就不用等。没有脚本，不会发消息。 */
    fun warmUp(serif: Boolean) = "<!DOCTYPE html><html lang=\"zh\" class=\"${if (serif) "serif" else ""}\"><head>$VIEWPORT${sheet("frame.css")}${sheet("reader.css")}</head>" +
        "<body><header class=\"r-head\"><h1><span class=\"no\">SCP-000</span>预热</h1></header><div id=\"page-content\"><p class=\"r-lead\"><strong>描述：</strong>项目编号，“引号”、Latin 123。</p></div>" +
        "<script>document.body.offsetHeight</script></body></html>"

    private fun sheet(name: String) = "<link rel=\"stylesheet\" href=\"$ASSET_PATH$name\">"

    private val embedded = Regex("<iframe\\b.*?</iframe\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val siteOnly = Regex("interwiki|styleframe|backmodule|credit(%3A|:)|resize-iframe|translation(%3A|:)|licensing", RegexOption.IGNORE_CASE)

    /**
     * 跨站链接栏、返回按钮等功能框架在应用里没有意义。要在浏览器看到之前去掉：每个框架都要建一个完整的页面、
     * 发一次请求，之后再删还要拆掉，比整理全文还慢。作者自己嵌入的 HTML 块保留，滚到附近才加载。
     */
    internal fun frames(html: String): String = embedded.replace(html) { match ->
        val tag = match.value
        val src = source.find(tag)?.groupValues?.get(1).orEmpty()
        when {
            src.isEmpty() || siteOnly.containsMatchIn(src) -> ""
            " loading=" in tag -> tag
            else -> "<iframe loading=\"lazy\"" + tag.substring("<iframe".length)
        }
    }

    private val image = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val source = Regex("\\bsrc=[\"']([^\"']*)", RegexOption.IGNORE_CASE)
    private val sized = Regex("\\s(width|height|loading)=", RegexOption.IGNORE_CASE)

    /**
     * 懒加载必须写在 HTML 里：等脚本运行时，浏览器已经开始下载所有图片了。
     * 第一张通常就在首屏，照常加载。以前量过尺寸的图片写上宽高，加载前就留好位置。
     */
    internal fun images(html: String, sizes: Map<String, Pair<Int, Int>>): String {
        var first = true
        return image.replace(html) { match ->
            val tag = match.value
            if (sized.containsMatchIn(tag)) return@replace tag.replaceRange(0, 4, "<img decoding=\"async\"" + if (" loading=" in tag) "" else " loading=\"lazy\"")
            val size = source.find(tag)?.groupValues?.get(1)?.replace("&amp;", "&")?.let(sizes::get)
            buildString(tag.length + 80) {
                append("<img decoding=\"async\"")
                if (first && "avatar.php" !in tag) first = false else append(" loading=\"lazy\"")
                size?.let { (width, height) -> append(" data-r width=\"").append(width).append("\" height=\"").append(height).append('"') }
                append(tag, 4, tag.length)
            }
        }
    }

    private fun header(frame: ReaderFrame): String {
        val (number, name) = splitTitle(frame.title)
        val entry = frame.entry
        return buildString {
            append("<header class=\"r-head\"><h1>")
            if (number != null && name.isNotEmpty()) append("<span class=\"no\">").append(escape(number)).append("</span>")
            append(escape(name.ifEmpty { number.orEmpty() })).append("</h1>")
            val meta = listOfNotNull(
                entry?.rating?.let { if (it > 0) "评分 +$it" else "评分 $it" },
                entry?.author?.takeIf { it.isNotBlank() },
                entry?.createdAt?.toLocalDate()?.toString()
            )
            val level = ObjectClass.of(entry?.objectClass)
            if (meta.isNotEmpty() || level != null) {
                append("<div class=\"r-meta\">")
                level?.let {
                    append("<span class=\"r-class\" style=\"--k:").append(it.color().css()).append("\">")
                    append(it.label).append("</span>")
                }
                append(escape(meta.joinToString(" · "))).append("</div>")
            }
            append("</header>")
        }
    }

    private fun footer(frame: ReaderFrame) = buildString {
        append("<footer class=\"r-foot\">")
        if (frame.tags.isNotEmpty()) {
            append("<div class=\"r-tags\">")
            frame.tags.forEach { append(link("tag/${android.net.Uri.encode(it)}", "", escape(it))) }
            append("</div>")
        }
        if (frame.previous != null || frame.next != null) {
            append("<nav class=\"r-nav\">")
            frame.previous?.let { append(link("previous", "", "<small>上一篇</small>" + escape(it.title))) }
            frame.next?.let { append(link("next", "next", "<small>下一篇</small>" + escape(it.title))) }
            append("</nav>")
        }
        append("</footer>")
    }

    private fun link(target: String, css: String, html: String) = "<a class=\"$css\" href=\"$SCHEME://$target\">$html</a>"

    private fun escape(text: String) = TextUtils.htmlEncode(text)

    private val httpSite = Regex("http://(?=[\\w.-]*(?:wdfiles|wikidot)\\.com)", RegexOption.IGNORE_CASE)

    /** wikidot 的图片和页面都支持 https；http 地址会被系统的明文限制拦下。 */
    internal fun secureLinks(html: String) = httpSite.replace(html, "https://")

    /** 只转换标签之外的文字，链接和文件名保持原样。 */
    internal fun toTraditional(html: String): String = try {
        val converter = JChineseConvertor.getInstance()
        buildString(html.length) {
            var index = 0
            while (index < html.length) {
                val tag = html.indexOf('<', index).let { if (it < 0) html.length else it }
                if (tag > index) append(converter.s2t(html.substring(index, tag)))
                if (tag == html.length) break
                val end = html.indexOf('>', tag).let { if (it < 0) html.length else it + 1 }
                append(html, tag, end)
                index = end
            }
        }
    } catch (failure: Exception) {
        Log.w("ScpReader", "s2t failed", failure)
        html
    }

    fun baseUrl(link: String) = DetailLinkResolver.toFullUrl(link)
}
