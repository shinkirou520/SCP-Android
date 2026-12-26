package info.free.scp.data.catalog

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicInteger

/** [progress] 为 1 时已经结束：扫完了，或者找够了。[entries] 只会在末尾增加，没有新结果时是同一个列表。 */
internal data class ScanState<T>(val entries: List<T>, val progress: Float)

/**
 * 并行扫描切片，按切片的先后合并结果。哪一片先扫完只影响进度，不影响结果的内容和顺序，
 * 所以同一个关键词每次得到的都是同样的前 [limit] 条。
 *
 * [read] 返回一片里命中的键，[resolve] 把键换成条目，查不到的可以跳过；每个键只换一次。
 * 找够或取消后不再开始新的切片。
 */
internal fun <T> orderedScan(
    slices: List<LongRange>, limit: Int, workers: Int,
    read: suspend (LongRange) -> List<String>,
    resolve: suspend (List<String>) -> List<T>
): Flow<ScanState<T>> = channelFlow {
    send(ScanState(emptyList(), if (slices.isEmpty()) 1f else 0f))
    val upcoming = AtomicInteger()
    val merging = Mutex()
    // 以下都在 merging 里读写；提前扫完的切片先放着，轮到它再合并
    val early = HashMap<Int, List<String>>()
    val seen = HashSet<String>()
    var entries = emptyList<T>()
    var merged = 0
    var finished = 0

    suspend fun merge() {
        while (entries.size < limit) {
            val fresh = (early.remove(merged) ?: return).filter(seen::add)
            merged++
            for (batch in fresh.chunked(limit)) {
                val found = resolve(batch).take(limit - entries.size)
                if (found.isNotEmpty()) entries = entries + found
                if (entries.size >= limit) return
            }
        }
    }

    coroutineScope {
        repeat(minOf(workers, slices.size)) {
            launch {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val index = upcoming.getAndIncrement()
                    if (index >= slices.size) break
                    val hits = read(slices[index])
                    merging.withLock {
                        if (entries.size < limit) {
                            early[index] = hits
                            finished++
                            merge()
                            val full = entries.size >= limit
                            if (full) upcoming.set(slices.size)
                            send(ScanState(entries, if (full) 1f else finished.toFloat() / slices.size))
                        }
                    }
                }
            }
        }
    }
}.buffer(Channel.CONFLATED) // 每次都是累计结果，界面来不及看的中间状态可以跳过
