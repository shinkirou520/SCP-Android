package info.free.scp.data.ai

import info.free.scp.util.normalizeLink

/** 一篇文章的一页。[number] 从 1 开始。 */
data class ArticlePage(val link: String, val html: String) {
    val number: Int get() = ArticlePages.number(link)
}

/**
 * 分成多页的文章。中文站有三种写法：`/scp-6500/offset/3` 是第 4 页，`/log/p/3` 是第 3 页，
 * `/x/offset/1/page3_limit/1` 是第 3 节。不带后缀的是第 1 页。
 */
internal object ArticlePages {
    private const val SUFFIX = "(?:offset|p)/\\d+(?:/page\\d+_limit/\\d+)?"
    private val page = Regex("(/.+?)/($SUFFIX)")

    /** 第 1 页的链接；各页都相同。 */
    fun base(link: String): String = normalizeLink(link).let { page.matchEntire(it)?.groupValues?.get(1) ?: it }

    fun number(link: String): Int {
        val suffix = page.matchEntire(normalizeLink(link))?.groupValues?.get(2) ?: return 1
        val parts = suffix.split('/')
        return when {
            parts.size > 2 -> parts[2].filter(Char::isDigit).toIntOrNull()
            parts[0] == "offset" -> parts[1].toIntOrNull()?.plus(1)
            else -> parts[1].toIntOrNull()
        } ?: 1
    }

    /** 这一页里出现的本文其他页。翻页按钮有时藏在隐藏元素或脚本里，所以直接在源码里找，不限于可见的链接。 */
    fun linked(html: String, base: String): List<String> =
        Regex(Regex.escape(base) + "/($SUFFIX)(?![\\w/-])", RegexOption.IGNORE_CASE).findAll(html).map { normalizeLink(it.value) }.distinct().toList()
}
