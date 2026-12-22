package info.free.scp.data.reading

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import info.free.scp.ScpApplication
import info.free.scp.util.normalizeLink

data class ReadingPosition(val fraction: Float, val savedAt: Long, val anchor: String = "")

/**
 * 每篇文档读到哪：滚动比例用于显示进度，anchor（reader.js 给出的“第几个段落:偏移”）用于准确回到原处。
 * 只留最近 [LIMIT] 篇，不进入备份。
 */
class ReadingPositions(private val prefs: SharedPreferences, private val now: () -> Long = System::currentTimeMillis) {
    fun get(link: String): ReadingPosition? = parse(prefs.getString(normalizeLink(link), null))

    fun all(): Map<String, ReadingPosition> =
        prefs.all.mapNotNull { (link, value) -> parse(value as? String)?.let { link to it } }.toMap()

    fun save(link: String, fraction: Float, anchor: String = "") {
        val key = normalizeLink(link)
        if (fraction < MIN_FRACTION) {
            if (prefs.contains(key)) prefs.edit { remove(key) }
            return
        }
        prefs.edit {
            putString(key, "${fraction.coerceAtMost(1f)}|${now()}|$anchor")
            val known = all() - key
            if (known.size >= LIMIT) {
                known.entries.sortedBy { it.value.savedAt }.take(known.size - LIMIT + 1).forEach { remove(it.key) }
            }
        }
    }

    private fun parse(stored: String?): ReadingPosition? {
        val (fraction, time, anchor) = stored?.split('|')?.takeIf { it.size == 3 } ?: return null
        return ReadingPosition(fraction.toFloatOrNull() ?: return null, time.toLongOrNull() ?: return null, anchor)
    }

    companion object {
        const val LIMIT = 300
        private const val MIN_FRACTION = 0.01f

        val instance by lazy {
            ReadingPositions(ScpApplication.context.getSharedPreferences("reading_positions", Context.MODE_PRIVATE))
        }
    }
}
