package info.free.scp.data.ai

import info.free.scp.SCPConstants.SCP_SITE_URL
import info.free.scp.util.normalizeLink
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** 交给模型的一篇资料。段落编号由 [letter] 加序号组成，如 `A12`。 */
data class SourceDoc(
    val letter: String,
    val link: String,
    val title: String,
    val paragraphs: List<String>,
    /** 篇幅太长，只取了开头。 */
    val shortened: Boolean = false,
    /** 正在读的文章的后续分页。 */
    val page: Boolean = false
) {
    val length: Int get() = paragraphs.sumOf { it.length }
}

/** 正文里提到的另一篇文章。 */
data class LinkMention(val link: String, val label: String, val count: Int)

/** 把文章的 HTML 变成一段段纯文字。文字本身不改动，这样引文才能回到页面上找到。 */
internal object SourceText {
    private const val SKIPPED = "script, style, iframe, svg, .page-rate-widget-box, .creditRate, .heritage-rating-module, .licensebox, " +
        ".modalcontainer, .footer-wikiwalk-nav, .collapsible-block-unfolded-link, sup.footnoteref, #toc"
    private val blocks = setOf(
        "p", "div", "li", "ul", "ol", "tr", "table", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "pre", "section",
        "article", "dl", "dt", "dd", "hr", "figure", "figcaption", "center", "details", "summary"
    )
    private val hidden = Regex("display\\s*:\\s*none", RegexOption.IGNORE_CASE)
    private val spaces = Regex("[ \\t\\u00a0\\u200b-\\u200f\\ufeff]+")
    private const val LONG_LINES = 300

    fun paragraphs(html: String): List<String> {
        val root = clean(html)
        val found = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            val text = current.toString().replace(spaces, " ")
            current.clear()
            // 整篇用换行分段的文章，一个 <p> 里可能有几千字
            val lines = if (text.length > LONG_LINES) text.split('\n') else listOf(text.replace('\n', ' '))
            lines.map { it.trim(' ', '|') }.filterTo(found) { line -> line.any(Char::isLetterOrDigit) }
        }
        fun walk(node: Node) {
            when (node) {
                is TextNode -> current.append(node.wholeText.replace('\n', ' '))
                is Element -> {
                    val name = node.normalName()
                    if (name == "br") current.append('\n')
                    val block = name in blocks
                    if (block) flush()
                    node.childNodes().forEach(::walk)
                    if (block) flush() else if (name == "td" || name == "th") current.append(" | ")
                }
            }
        }
        walk(root)
        flush()
        return found
    }

    private fun clean(html: String): Element {
        val body = Jsoup.parse(html).body()
        body.select(SKIPPED).remove()
        // 收起的折叠块和标签页也是正文；其余写死隐藏的是给脚本或样式用的
        body.select("[style]").filter {
            hidden.containsMatchIn(it.attr("style")) && !it.hasClass("collapsible-block-unfolded") &&
                !it.hasClass("collapsible-block-folded") && it.parent()?.hasClass("yui-content") != true
        }.forEach { it.remove() }
        return body
    }

    private val otherPages = Regex("^/(forum|local--|system:|feed|user:|nav:|component:|theme:|admin:|search|main$|contact|scp-series|join|sandbox)")
    private val file = Regex("\\.(png|jpe?g|gif|webp|svg|css|js|mp3|mp4|pdf)$", RegexOption.IGNORE_CASE)
    private val designation = Regex("SCP-(?:CN-)?\\d{3,4}(?:-(?:J|EX))?(?![\\d-]*\\d)", RegexOption.IGNORE_CASE)

    /** 站内链接，以及只写了编号、没有加链接的文档；出现次数多的在前。 */
    fun mentions(html: String, own: String): List<LinkMention> {
        val self = normalizeLink(own)
        val body = clean(html)
        val labels = LinkedHashMap<String, String>()
        val counts = HashMap<String, Int>()
        fun add(link: String, label: String) {
            if (link == self || link.length < 2) return
            labels.putIfAbsent(link, label)
            counts.merge(link, 1, Int::plus)
        }
        body.select("a[href]").forEach { anchor ->
            val href = anchor.attr("href").trim()
            val site = href.startsWith("/") && !href.startsWith("//") ||
                href.substringAfter("://").startsWith(SCP_SITE_URL.substringAfter("://") + "/")
            val link = normalizeLink(href)
            if (site && link.startsWith("/") && !otherPages.containsMatchIn(link) && !file.containsMatchIn(link)) {
                add(link, anchor.text().trim())
            }
        }
        designation.findAll(body.text()).forEach { add("/" + it.value.lowercase(), it.value) }
        return labels.map { (link, label) -> LinkMention(link, label, counts.getValue(link)) }.sortedByDescending { it.count }
    }

    /** 只留文字和数字。空白、标点、全角半角的差别不算引文错误。 */
    fun squash(text: String): String = buildString(text.length) {
        text.forEach { char ->
            val plain = if (char in '！'..'～') char - 0xFEE0 else char
            if (plain.isLetterOrDigit()) append(plain.lowercaseChar())
        }
    }
}
