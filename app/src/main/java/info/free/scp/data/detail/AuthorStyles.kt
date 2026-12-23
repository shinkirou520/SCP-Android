package info.free.scp.data.detail

import android.content.Context
import androidx.core.content.edit
import info.free.scp.ScpApplication
import info.free.scp.service.HttpManager
import info.free.scp.service.await
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import java.io.File
import java.io.IOException

/**
 * 一篇文章在原站用到的样式，按原来的顺序。正文数据只有 HTML，作者写的 CSS 在抓取时就丢了，只能从原页面取。
 * [themed] 表示作者为这篇设计了自己的外观，而不只是用了评分、分级栏之类的公用组件。
 */
class AuthorStyle(val blocks: List<String>) {
    val themed: Boolean = blocks.any(::isDesign)

    companion object {
        private val block = Regex("<style[^>]*>(.*?)</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val comment = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
        private val import = Regex("@import[^;]*;?")
        private val theme = Regex("theme(%3A|:)|black-highlighter", RegexOption.IGNORE_CASE)
        private val component = Regex("\\.anom-bar|\\.creditRate|\\.credit|\\.logical-link|#u-adult|\\.fader|\\.preview")

        /** 全站每页都有的两段：隐藏某个用户名、旧表格配色，与文章无关。 */
        private val siteWide = Regex("user:info/adminbright|^\\s*\\.alt-block-0", RegexOption.IGNORE_CASE)
        private const val SITE_THEME = "common--theme/base"

        fun parse(page: String): AuthorStyle {
            val found = block.findAll(page).map { it.groupValues[1] }.filterNot { siteWide.containsMatchIn(it) || it.isBlank() }.toList()
            // 同一个组件引用几次就会重复几次，留最后一份，层叠结果不变
            return AuthorStyle(found.filterIndexed { index, css -> found.lastIndexOf(css) == index })
        }

        private fun isDesign(css: String): Boolean {
            if (SITE_THEME in css) return false
            if (import.findAll(css).any { theme.containsMatchIn(it.value) }) return true
            val rules = css.replace(comment, "").replace(import, "").trim()
            return rules.length > 200 && !component.containsMatchIn(rules)
        }
    }
}

internal object AuthorStyles {
    private const val REFRESH_AFTER = 30L * 86_400_000
    private const val MAX_PAGE = 4L * 1024 * 1024
    private val directory by lazy { File(ScpApplication.context.cacheDir, "reader/styles") }
    private val choices by lazy { ScpApplication.context.getSharedPreferences("article_styles", Context.MODE_PRIVATE) }

    /** 用户为这一篇选过的样式：true 原版，false 统一，null 没选过。 */
    fun choice(link: String): Boolean? = normalizeLink(link).let { if (choices.contains(it)) choices.getBoolean(it, false) else null }

    fun choose(link: String, original: Boolean) = choices.edit { putBoolean(normalizeLink(link), original) }

    suspend fun cached(link: String): AuthorStyle? = withContext(Dispatchers.IO) {
        try {
            val file = file(link)
            if (!file.isFile) null
            else JSONArray(file.readText()).let { rows -> AuthorStyle(List(rows.length(), rows::getString)) }
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    fun isStale(link: String): Boolean = System.currentTimeMillis() - file(link).lastModified() > REFRESH_AFTER

    /** 失败时为 null，不影响统一样式阅读。 */
    suspend fun fetch(link: String): AuthorStyle? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(DetailLinkResolver.toFullUrl(normalizeLink(link))).build()
            val page = HttpManager.client.newCall(request).await().use { response ->
                if (!response.isSuccessful) return@withContext null
                response.body.source().run {
                    request(MAX_PAGE)
                    buffer.readUtf8(minOf(buffer.size, MAX_PAGE))
                }
            }
            AuthorStyle.parse(page).also { save(link, it) }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null // 链接不是合法网址
        }
    }

    /** 已经为别的用途取到了原页面，顺便留下样式。 */
    suspend fun keep(link: String, page: String) = withContext(Dispatchers.IO) {
        try {
            save(link, AuthorStyle.parse(page))
        } catch (_: IOException) {
            // 没存下来就等页面打开后再取
        }
    }

    private fun save(link: String, style: AuthorStyle) {
        directory.mkdirs()
        val target = file(link)
        val fresh = File(directory, "${target.name}.new")
        fresh.writeText(JSONArray(style.blocks).toString())
        if (!fresh.renameTo(target)) fresh.delete()
    }

    private fun file(link: String) = File(directory, fileKey(link))
}

/** 链接可能含有斜杠和很长的编码，用摘要当文件名。 */
internal fun fileKey(link: String): String =
    java.security.MessageDigest.getInstance("SHA-1").digest(normalizeLink(link).toByteArray()).joinToString("") { "%02x".format(it) }
