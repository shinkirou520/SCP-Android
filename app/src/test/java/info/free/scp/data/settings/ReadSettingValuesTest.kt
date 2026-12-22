package info.free.scp.data.settings

import info.free.scp.SCPConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ReadSettingValuesTest {
    @Test
    fun hanzTypeReadsLegacyStringValues() {
        // 旧版 DropDownPreference 存的是字符串 "0"/"1"
        assertEquals(SCPConstants.SIMPLE, FakeSharedPreferences(mapOf(KEY_DETAIL_HANZ_TYPE to "0")).readHanzType())
        assertEquals(SCPConstants.TRADITIONAL, FakeSharedPreferences(mapOf(KEY_DETAIL_HANZ_TYPE to "1")).readHanzType())
    }

    @Test
    fun hanzTypeAcceptsIntAndFallsBackToSimplified() {
        assertEquals(SCPConstants.TRADITIONAL, FakeSharedPreferences(mapOf(KEY_DETAIL_HANZ_TYPE to 1)).readHanzType())
        // 从未设置过：按简体（旧 UI 默认值显示“繁体”但从未落盘，旧代码缺省为 0）
        assertEquals(SCPConstants.SIMPLE, FakeSharedPreferences().readHanzType())
        assertEquals(SCPConstants.SIMPLE, FakeSharedPreferences(mapOf(KEY_DETAIL_HANZ_TYPE to "abc")).readHanzType())
        assertEquals(SCPConstants.SIMPLE, FakeSharedPreferences(mapOf(KEY_DETAIL_HANZ_TYPE to 7)).readHanzType())
    }

    @Test
    fun hanzTypeIsWrittenAsStringAndRoundTrips() {
        val prefs = FakeSharedPreferences()
        prefs.edit().putHanzType(SCPConstants.TRADITIONAL).apply()
        assertEquals("1", prefs.values[KEY_DETAIL_HANZ_TYPE])
        assertEquals(SCPConstants.TRADITIONAL, prefs.readHanzType())
        prefs.edit().putHanzType(SCPConstants.SIMPLE).apply()
        assertEquals("0", prefs.values[KEY_DETAIL_HANZ_TYPE])
        assertEquals(SCPConstants.SIMPLE, prefs.readHanzType())
    }

    @Test
    fun fontSizeParsesStoredValuesAndClampsToRange() {
        assertEquals(12, storedFontSize("12px"))
        assertEquals(19, storedFontSize("19px"))
        assertEquals(16, storedFontSize(null))
        assertEquals(16, storedFontSize("big"))
        assertEquals(28, storedFontSize("40px"))
        assertEquals(12, storedFontSize("8px"))
        AppSettings.FONT_SIZES.forEach { assertEquals(it, storedFontSize(textSizeToStored(it))) }
    }

    @Test
    fun uiSettingsReadOldPreferencesAndIgnoreOutOfRangeValues() {
        val old = AppSettings.load(FakeSharedPreferences(mapOf(
            KEY_DETAIL_TEXT_SIZE to "18px", KEY_DETAIL_HANZ_TYPE to "1", KEY_HIDE_FINISHED to true)))
        assertEquals(18, old.reader.fontSize)
        assertTrue(old.reader.traditional)
        assertTrue(old.hideRead)
        assertEquals(ThemeMode.SYSTEM, old.theme)
        val broken = AppSettings.load(FakeSharedPreferences(mapOf(
            "theme_mode" to 9, "detail_line_height" to 9f, "detail_max_width" to 1)))
        assertEquals(ThemeMode.SYSTEM, broken.theme)
        assertEquals(2.4f, broken.reader.lineHeight)
        assertEquals(560, broken.reader.maxWidth)
    }

    @Test
    fun userCodeIsGeneratedOnceAndStaysStable() {
        val prefs = FakeSharedPreferences()
        val first = prefs.stableUserCode(Random(1))
        assertTrue(first in 0 until USER_CODE_BOUND)
        // 之后即便换了随机源也不变
        repeat(5) { assertEquals(first, prefs.stableUserCode(Random(it + 100))) }
        assertEquals(first, prefs.values[KEY_USER_CODE])
    }

    @Test
    fun userCodeKeepsExistingValueIncludingZero() {
        assertEquals(0, FakeSharedPreferences(mapOf(KEY_USER_CODE to 0)).stableUserCode(Random(5)))
        assertEquals(321, FakeSharedPreferences(mapOf(KEY_USER_CODE to 321)).stableUserCode(Random(5)))
    }

    @Test
    fun keysKeepLegacyNames() {
        assertEquals("read_settings", READ_SETTINGS_FILE)
        assertEquals("hide_finished_article", KEY_HIDE_FINISHED)
        assertEquals("detail_text_size", KEY_DETAIL_TEXT_SIZE)
        assertEquals("detail_hanz_type", KEY_DETAIL_HANZ_TYPE)
    }
}
