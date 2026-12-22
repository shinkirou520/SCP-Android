package info.free.scp.data.reading

import info.free.scp.data.settings.FakeSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadingPositionsTest {
    private var clock = 0L
    private val prefs = FakeSharedPreferences()
    private val positions = ReadingPositions(prefs) { ++clock }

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
        prefs.values.clear()
        repeat(305) { positions.save("/scp-$it", 0.5f) }
        assertEquals(300, positions.all().size)
        assertNull(positions.get("/scp-0"))
        assertEquals(0.5f, positions.get("/scp-304")?.fraction)
    }
}
