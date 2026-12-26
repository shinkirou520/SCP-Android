package info.free.scp.ui.reader

import info.free.scp.data.detail.DetailReadResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ReaderCacheTest {
    private var revision = 0
    private val cache = ReaderCache(400_000) { revision } // 文章和正文各 20 万字节，约 10 万字

    private fun article(length: Int) = LoadedArticle(null, DetailReadResult.Hit("字".repeat(length), null), emptyList(), null, null)

    @Test fun longArticlesTakeTheRoomOfManyShortOnes() {
        repeat(9) { cache.keep("/short$it", article(10_000), cache.now()) }
        assertEquals("短文能留很多篇", 9, (0 until 9).count { cache.article("/short$it") != null })
        cache.keep("/long", article(60_000), cache.now())
        assertNotNull(cache.article("/long"))
        assertEquals("最早的几篇让位", listOf(6, 7, 8), (0 until 9).filter { cache.article("/short$it") != null })
        cache.keep("/huge", article(200_000), cache.now())
        assertNull("单篇超过容量就不留", cache.article("/huge"))
    }

    @Test fun updatedTextIsNeverServedFromTheCache() {
        cache.keep("/a", article(10), cache.now())
        cache.keepBody("/a|false|1", "旧正文")
        val since = cache.now()
        revision++
        assertNull(cache.article("/a"))
        assertNull(cache.body("/a|false|1"))
        cache.keep("/b", article(10), since)
        assertNull("更新前开始读、更新后才读完的也不留", cache.article("/b"))
        cache.keep("/b", article(10), cache.now())
        assertNotNull(cache.article("/b"))
    }

    @Test fun memoryPressureFreesTheOldestFirst() {
        repeat(8) { cache.keep("/$it", article(10_000), cache.now()) }
        cache.halve()
        assertEquals(listOf(5, 6, 7), (0 until 8).filter { cache.article("/$it") != null }.takeLast(3))
        assertNull(cache.article("/0"))
        cache.clear()
        assertNull(cache.article("/7"))
    }

    @Test fun forgetsOnlyTheBodiesOfOneArticle() {
        cache.keepBody("/a|false|1", "甲")
        cache.keepBody("/a|true|1", "甲繁")
        cache.keepBody("/ab|false|1", "乙")
        cache.forgetBodies("/a|")
        assertEquals(listOf(null, null, "乙"), listOf("/a|false|1", "/a|true|1", "/ab|false|1").map(cache::body))
    }

    @Test fun capacityFollowsTheDevice() {
        val mib = 1024 * 1024
        assertEquals(listOf(6, 25, 48), listOf(48, 256, 1024).map { ReaderCache.capacity(it) / mib })
    }
}
