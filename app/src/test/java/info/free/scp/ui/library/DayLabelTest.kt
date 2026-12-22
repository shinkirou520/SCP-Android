package info.free.scp.ui.library

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DayLabelTest {
    @Test
    fun usesRelativeNamesForTheLastTwoDays() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.of(2026, 1, 1)
        fun label(day: LocalDate) = dayLabel(day.atTime(23, 59).atZone(zone).toInstant().toEpochMilli(), today, zone)
        assertEquals("今天", label(today))
        assertEquals("昨天", label(today.minusDays(1)))
        assertEquals("2025年12月30日", label(today.minusDays(2)))
    }
}
