package info.free.scp.ui.reader

import android.text.TextUtils
import android.util.Log
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import info.free.scp.data.catalog.CatalogEntry
import info.free.scp.data.catalog.ObjectClass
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

    fun compose(
        body: String,
        frame: ReaderFrame,
        look: ReaderLook,
        traditional: Boolean,
        restore: Pair<Float, String>? = null
    ): String {
        val text: (String) -> String = { if (traditional) toTraditional(it) else it }
        val classes = listOfNotNull("night".takeIf { look.night }, "serif".takeIf { look.serif }, "trad".takeIf { traditional })
        return buildString(body.length + 4096) {
            append("<!DOCTYPE html><html lang=\"zh\" class=\"").append(classes.joinToString(" "))
            append("\" style=\"").append(look.inlineStyle()).append("\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<link rel=\"stylesheet\" href=\"").append(ASSET_PATH).append("reader.css\">")
            append("<script src=\"").append(ASSET_PATH).append("reader.js\"></script>")
            restore?.let { (fraction, anchor) ->
                append("<script>window.__restore=").append(JSONObject(mapOf("fraction" to fraction, "anchor" to anchor)))
                append("</script>")
            }
            append("</head><body>")
            append(text(header(frame)))
            append(secureLinks(text(body)))
            append(text(footer(frame)))
            append("</body></html>")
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
