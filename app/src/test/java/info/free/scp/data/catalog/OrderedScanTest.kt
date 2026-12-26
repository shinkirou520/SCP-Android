package info.free.scp.data.catalog

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class OrderedScanTest {
    private val slices = detailSlices(20_000, 1000) // 20 片
    private val everything = slices.flatMap { range -> List(40) { "/${range.first + it}" } }
    private fun hits(range: LongRange) = List(40) { "/${range.first + it}" }

    @Test fun resultsDoNotDependOnWhichSliceFinishesFirst() = runTest {
        repeat(20) { seed ->
            val random = Random(seed)
            val states = orderedScan(slices, 500, 4, { delay(random.nextLong(1, 1000)); hits(it) }, { it }).toList()
            assertEquals("第 $seed 次", everything.take(500), states.last().entries)
            assertEquals(1f, states.last().progress)
            states.zipWithNext { a, b ->
                assertEquals("已经显示的不会被换掉", a.entries, b.entries.take(a.entries.size))
                assertTrue(b.progress >= a.progress)
            }
        }
    }

    @Test fun eachLinkIsResolvedOnceAndUnknownOnesAreSkipped() = runTest {
        val asked = ArrayList<String>()
        val result = orderedScan(slices, 500, 4, { hits(it) + "/每一片都有" }, { links ->
            asked += links
            links.filter { it.hashCode() % 2 == 0 }
        }).last()
        assertEquals(asked.toSet().size, asked.size)
        assertEquals((hits(slices[0]) + "/每一片都有" + everything.drop(40)).filter { it.hashCode() % 2 == 0 }.take(500), result.entries)
    }

    @Test fun stopsReadingOnceFull() = runTest {
        var read = 0
        val result = orderedScan(slices, 50, 4, { read++; delay(10); hits(it) }, { it }).last()
        assertEquals(everything.take(50), result.entries)
        assertEquals(1f, result.progress)
        assertTrue("读了 $read 片", read <= 8)
    }

    @Test fun cancellingStopsTheRemainingSlices() = runTest {
        var read = 0
        val gate = CompletableDeferred<Unit>()
        val job = launch { orderedScan(slices, 500, 4, { read++; gate.await(); hits(it) }, { it }).collect { } }
        runCurrent()
        job.cancel()
        gate.complete(Unit)
        job.join()
        assertEquals("只有已经开始的四片", 4, read)
    }

    @Test fun anEmptyLibraryFinishesAtOnce() = runTest {
        assertEquals(listOf(ScanState(emptyList<String>(), 1f)), orderedScan(emptyList(), 500, 4, ::hits, { it }).toList())
    }
}
