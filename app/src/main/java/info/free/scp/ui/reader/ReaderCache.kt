package info.free.scp.ui.reader

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.util.LruCache
import info.free.scp.data.detail.DetailReadResult

/**
 * 最近看过的文章和处理好的正文。按文字实际占的内存计算，一篇超长文会挤掉好几篇短的；单篇就超过容量的不留。
 * [revision] 变了表示本地正文更新过，旧内容全部作废，包括更新前就开始读、更新后才读完的那一篇。
 */
internal class ReaderCache(bytes: Int, private val revision: () -> Int) {
    private val articles = sized<LoadedArticle>(bytes / 2) { article ->
        ENTRY + BYTES_PER_CHAR * ((article.result as? DetailReadResult.Hit)?.html?.length ?: 0)
    }
    private val bodies = sized<String>(bytes / 2) { ENTRY + BYTES_PER_CHAR * it.length }
    private var seen = revision()

    /** 开始读之前取一个，放进来时交还。 */
    @Synchronized
    fun now(): Int {
        val current = revision()
        if (current != seen) {
            clear()
            seen = current
        }
        return current
    }

    fun article(link: String): LoadedArticle? {
        now()
        return articles.get(link)
    }

    fun keep(link: String, article: LoadedArticle, since: Int) {
        if (now() == since) articles.put(link, article)
    }

    fun body(key: String): String? {
        now()
        return bodies.get(key)
    }

    /** 键里带着原文的摘要，不会取到别的版本。 */
    fun keepBody(key: String, body: String) {
        bodies.put(key, body)
    }

    fun forgetBodies(prefix: String) = bodies.snapshot().keys.filter { it.startsWith(prefix) }.forEach(bodies::remove)

    fun clear() {
        articles.evictAll()
        bodies.evictAll()
    }

    /** 只留最近用过的一半。 */
    fun halve() {
        articles.trimToSize(articles.size() / 2)
        bodies.trimToSize(bodies.size() / 2)
    }

    private fun <V : Any> sized(bytes: Int, size: (V) -> Int) = object : LruCache<String, V>(bytes) {
        override fun sizeOf(key: String, value: V) = size(value)
    }

    companion object {
        /** 含有中文的字符串每个字占两个字节。 */
        private const val BYTES_PER_CHAR = 2
        private const val ENTRY = 1024
        private const val MIB = 1024 * 1024

        /** 系统允许应用用的内存越多，缓存越大：256 MB 的手机约 25 MB。 */
        fun capacity(context: Context): Int = capacity(context.getSystemService(ActivityManager::class.java).memoryClass)

        internal fun capacity(memoryClass: Int): Int = (memoryClass * MIB / 10).coerceIn(6 * MIB, 48 * MIB)
    }
}

/** 系统内存紧张时交还阅读页占着的东西。正在看的文章不受影响，回到上一篇时重新读一次。 */
internal fun trimReaderMemory(level: Int) {
    // Android 14 起，应用在前台时不再通知，只在退到后台后通知
    @Suppress("DEPRECATION")
    when {
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
            WebViewPool.releaseSpare()
            ArticleLoader.cache.halve()
        }
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
            WebViewPool.releaseSpare()
            ArticleLoader.cache.clear()
        }
    }
}
