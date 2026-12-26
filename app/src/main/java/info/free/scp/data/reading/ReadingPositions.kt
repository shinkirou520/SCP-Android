package info.free.scp.data.reading

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import info.free.scp.ScpApplication
import info.free.scp.Startup
import info.free.scp.util.normalizeLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class ReadingPosition(val fraction: Float, val savedAt: Long, val anchor: String = "")

/**
 * 每篇文档读到哪：滚动比例用于显示进度，anchor（reader.js 给出的“第几个段落:偏移”）用于准确回到原处。
 * 只留最近 [LIMIT] 篇，不进入备份。
 *
 * 全部记录只在第一次用到时解析一次，之后都在内存里，按保存时间从旧到新排列；短时间内的多次改动合并成一次写入。
 */
class ReadingPositions(
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis
) {
    private val entries: LinkedHashMap<String, ReadingPosition> by lazy {
        prefs.all.mapNotNull { (link, value) -> parse(value as? String)?.let { link to it } }
            .sortedBy { it.second.savedAt }.toMap(LinkedHashMap())
    }

    /** 内存里已经改了、还没写进偏好的。 */
    private val unsaved = HashSet<String>()
    private var waiting = false

    @Synchronized
    fun get(link: String): ReadingPosition? = entries[normalizeLink(link)]

    @Synchronized
    fun all(): Map<String, ReadingPosition> = HashMap(entries)

    @Synchronized
    fun save(link: String, fraction: Float, anchor: String = "") {
        val key = normalizeLink(link)
        val known = entries.remove(key) // 重新放进去才会排到最后
        if (fraction >= MIN_FRACTION) {
            entries[key] = ReadingPosition(fraction.coerceAtMost(1f), now(), anchor)
            while (entries.size > LIMIT) entries.keys.first().let { oldest ->
                entries.remove(oldest)
                unsaved += oldest
            }
        } else if (known == null) return
        unsaved += key
        if (waiting) return
        waiting = true
        scope.launch {
            delay(WRITE_AFTER)
            flush()
        }
    }

    /** 立刻交给系统写入。离开阅读页、退到后台时调用；写文件本身在系统的后台线程。 */
    @Synchronized
    fun flush() {
        waiting = false
        if (unsaved.isEmpty()) return
        prefs.edit {
            unsaved.forEach { key ->
                val position = entries[key]
                if (position == null) remove(key) else putString(key, "${position.fraction}|${position.savedAt}|${position.anchor}")
            }
        }
        unsaved.clear()
    }

    private fun parse(stored: String?): ReadingPosition? {
        val (fraction, time, anchor) = stored?.split('|')?.takeIf { it.size == 3 } ?: return null
        return ReadingPosition(fraction.toFloatOrNull() ?: return null, time.toLongOrNull() ?: return null, anchor)
    }

    companion object {
        const val LIMIT = 300
        private const val MIN_FRACTION = 0.01f
        private const val WRITE_AFTER = 2_000L

        val instance by lazy {
            ReadingPositions(ScpApplication.context.getSharedPreferences("reading_positions", Context.MODE_PRIVATE), Startup.scope)
        }
    }
}
