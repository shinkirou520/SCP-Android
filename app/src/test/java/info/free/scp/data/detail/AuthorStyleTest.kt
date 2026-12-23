package info.free.scp.data.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthorStyleTest {
    private val site = "<style type=\"text/css\">/* theme */ @import url(https://x/common--theme/base/css/style.css);</style>"
    private val rules = "#main-content { background: #111; color: #eee; } ".repeat(6)

    @Test
    fun plainPagesHaveNoDesign() {
        val page = "$site<style>.printuser a[href=\"http://www.wikidot.com/user:info/adminbright\"]{display:none}</style><style>.alt-block-0{color:red}</style>"
        val style = AuthorStyle.parse(page)
        assertEquals(1, style.blocks.size)
        assertFalse(style.themed)
    }

    @Test
    fun componentsAreNotAThemeButAuthorRulesAre() {
        assertFalse(AuthorStyle.parse("$site<style>.anom-bar { $rules }</style>").themed)
        assertTrue(AuthorStyle.parse("$site<style>$rules</style>").themed)
        assertTrue(AuthorStyle.parse("$site<style>@import url(https://x/local--code/theme%3Aabc/1);</style>").themed)
    }

    @Test
    fun repeatedComponentsKeepTheLastCopy() {
        assertEquals(listOf("b", "a"), AuthorStyle.parse("<style>a</style><style>b</style><style>a</style>").blocks)
    }
}
