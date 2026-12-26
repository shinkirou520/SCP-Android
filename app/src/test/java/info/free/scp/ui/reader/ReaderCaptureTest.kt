package info.free.scp.ui.reader

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderCaptureTest {
    private class Page(override val height: Int, var total: Int) : CapturePage {
        override var scrollY = 0
        override val scrollRange get() = (total - height).coerceAtLeast(0)
        override fun scrollTo(y: Int) {
            scrollY = y.coerceIn(0, scrollRange)
        }
    }

    private fun sweep(page: Page, top: Int, bottom: Int, onScreen: (Int) -> Unit = {}): Pair<Int, List<Int>> {
        val seen = ArrayList<Int>()
        val reached = runBlocking {
            ReaderCapture.sweep(top, bottom, page) {
                seen += it
                check(seen.size < 100) { "停不下来" }
                onScreen(it)
            }
        }
        return reached to seen
    }

    @Test fun coversEveryScreenOnce() {
        assertEquals(2500 to listOf(0, 1000, 1500), sweep(Page(1000, 2500), 0, 2500))
        assertEquals("第二张图从中间接着", 5000 to listOf(3000, 4000), sweep(Page(1000, 9000), 3000, 5000))
        assertEquals("不满一屏的短文", 400 to listOf(0), sweep(Page(1000, 400), 0, 400))
    }

    @Test fun stopsWhenThePageGetsShorter() {
        val page = Page(1000, 8000)
        val (reached, seen) = sweep(page, 0, 8000) { if (it == 2000) page.total = 3500 }
        assertEquals("截到新的结尾为止", 3500, reached)
        assertEquals(listOf(0, 1000, 2000, 2500), seen)
        assertEquals("从已经不存在的地方开始时一屏都不截", 5000 to emptyList<Int>(), sweep(page, 5000, 8000))
    }

    @Test fun aGrowingPageKeepsTheOriginalEnd() {
        val page = Page(1000, 3000)
        assertEquals(3000 to listOf(0, 1000, 2000), sweep(page, 0, 3000) { page.total += 700 })
    }

    @Test fun imageHeightFollowsMemoryAndWidth() {
        val gigabyte = 1L shl 30
        assertEquals(8000, ReaderCapture.imageHeight(1080, 2200, 2 * gigabyte))
        assertTrue(ReaderCapture.imageHeight(1080, 2200, gigabyte / 12) in 4400..7999)
        assertEquals("再紧张也有两屏", 4400, ReaderCapture.imageHeight(1080, 2200, 0))
        assertTrue("越宽越矮", ReaderCapture.imageHeight(2560, 1500, gigabyte / 6) < ReaderCapture.imageHeight(1080, 1500, gigabyte / 6))
    }
}
