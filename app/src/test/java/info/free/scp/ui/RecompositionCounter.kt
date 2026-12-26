package info.free.scp.ui

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi

/** 数一段操作里每个组件重新执行了几次，被跳过的不算。用的是系统性能工具（Composition tracing）读的同一套埋点。 */
@OptIn(InternalComposeTracingApi::class)
object RecompositionCounter {
    /** 组件名到次数，只算应用自己的；组件里的内容块（lambda）算在组件头上。 */
    fun count(action: () -> Unit): Map<String, Int> {
        val counts = HashMap<String, Int>()
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventEnd() = Unit
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (!info.startsWith("info.free.scp.")) return
                val name = info.substringBefore(" (").replace(".<anonymous>", "").substringAfterLast('.')
                synchronized(counts) { counts.merge(name, 1, Int::plus) }
            }
        })
        try {
            action()
        } finally {
            Composer.setTracer(null)
        }
        return synchronized(counts) { counts.toSortedMap() }
    }
}
