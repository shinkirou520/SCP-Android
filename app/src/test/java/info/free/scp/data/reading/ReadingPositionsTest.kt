package info.free.scp.data.reading

import info.free.scp.data.settings.FakeSharedPreferences
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingPositionsTest {
    private var clock = 0L
    private val prefs = FakeSharedPreferences()
    private val scope = TestScope()
    private val positions = reopened()

    private fun reopened() = ReadingPositions(prefs, scope) { ++clock }

    @Test
    fun keepsFractionAndAnchorUnderTheNormalizedLink() {
        positions.save("/SCP-173", 0.5f, "12:40")
        assertEquals(ReadingPosition(0.5f, 1, "12:40"), positions.get("/scp-173"))
    }

    @Test
    fun scrollingBackToTheTopForgetsThePosition() {
        positions.save("/scp-173", 0.5f)
        positions.save("/scp-173", 0f)
        assertNull(positions.get("/scp-173"))
    }

    @Test
    fun ignoresBrokenValuesAndDropsTheOldestBeyondTheLimit() {
        prefs.values["/broken"] = "x"
        assertNull(positions.get("/broken"))
        repeat(305) { positions.save("/scp-$it", 0.5f) }
        assertEquals(300, positions.all().size)
        assertNull(positions.get("/scp-0"))
        assertEquals(0.5f, positions.get("/scp-304")?.fraction)
        positions.flush()
        assertEquals(positions.all(), reopened().all())
    }

    /** 再读一次的文章算最近的，淘汰时留下。 */
    @Test
    fun readingAgainKeepsAnOldArticle() {
        repeat(300) { positions.save("/scp-$it", 0.5f) }
        positions.save("/scp-0", 0.6f)
        positions.save("/scp-new", 0.1f)
        assertEquals(0.6f, positions.get("/scp-0")?.fraction)
        assertNull(positions.get("/scp-1"))
    }

    @Test
    fun manySavesBecomeOneWrite() {
        repeat(10) { positions.save("/scp-173", 0.1f + it / 100f, "$it:0") }
        assertTrue(prefs.values.isEmpty())
        scope.testScheduler.advanceUntilIdle()
        assertEquals("0.19|10|9:0", prefs.values["/scp-173"])
        positions.save("/scp-173", 0f)
        positions.flush()
        assertTrue(prefs.values.isEmpty())
    }

    /** 旧版本存下的格式照样能读。 */
    @Test
    fun readsWhatEarlierVersionsStored() {
        prefs.values["/scp-049"] = "0.25|77|3:-12"
        assertEquals(ReadingPosition(0.25f, 77, "3:-12"), reopened().get("/scp-049"))
    }
}
