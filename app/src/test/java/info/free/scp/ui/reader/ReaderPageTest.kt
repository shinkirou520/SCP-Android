package info.free.scp.ui.reader

import info.free.scp.MainActivity
import info.free.scp.data.detail.AuthorStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ReaderPageTest {
    private val site = "https://scp-wiki-cn.wikidot.com"

    /** 网站自己的功能框架在浏览器看到之前就去掉；作者嵌入的 HTML 块留着，滚到附近才加载。 */
    @Test
    fun onlyTheAuthorsOwnFramesReachTheBrowser() {
        val own = "<iframe src=\"/scp-087/html/40c5-49\" class=\"html-block-iframe\"></iframe>"
        val site = listOf(
            "//interwiki.scpwikicn.com/styleFrame.html?priority=0&amp;css=a%3Eb", "https://scp-wiki-cn.wdfiles.com/local--code/credit%3Abackmodule/4", ""
        ).joinToString("") { "<p><IFRAME style=\"display: none\" src=\"$it\">旧浏览器\n的提示</IFRAME></p>" }
        assertEquals("<p></p><p></p><p></p><p>前</p><iframe loading=\"lazy\"" + own.removePrefix("<iframe") + "后", ReaderHtml.frames("$site<p>前</p>${own}后"))
        val chosen = "<iframe loading=\"eager\" src=\"/a/html/b\"></iframe>"
        assertEquals("作者写明的加载方式不改", chosen, ReaderHtml.frames(chosen))
    }

    /** 脚本分成几个文件，页面拿到的仍是一个：按文件名的顺序接起来，外面包一层函数，不往页面里漏名字。 */
    @Test
    fun scriptFilesAreJoinedInOrder() {
        val assets = RuntimeEnvironment.getApplication().assets
        val script = ReaderScript.bytes(assets).decodeToString()
        assertTrue(script.startsWith("(function () {\n'use strict';\n") && script.endsWith("})();\n"))
        val parts = assets.list("reader/js").orEmpty().sorted().map { name -> assets.open("reader/js/$name").bufferedReader().use { it.readText() } }
        assertTrue(parts.size > 5)
        val places = parts.map(script::indexOf)
        assertTrue("$places", places.first() > 0 && places == places.sorted())
        assertTrue("window.Reader = {" in script)
    }

    @Test
    fun linksGoToTheRightPlace() {
        assertEquals(ReaderLink.Previous, readerLinkTarget("scp-reader://previous"))
        assertEquals(ReaderLink.Next, readerLinkTarget("scp-reader://next"))
        assertEquals(ReaderLink.Tag("%E5%8E%9F%E5%88%9B"), readerLinkTarget("scp-reader://tag/%E5%8E%9F%E5%88%9B"))
        assertEquals(ReaderLink.Document("/scp-173"), readerLinkTarget("$site/SCP-173#toc1"))
        assertEquals(ReaderLink.Document("/scp-173"), readerLinkTarget("http://scp-wiki-cn.wikidot.com/scp-173"))
        assertEquals(ReaderLink.External("$site/forum/t-1/x"), readerLinkTarget("$site/forum/t-1/x"))
        assertEquals(ReaderLink.External("https://scp-wiki.wikidot.com/scp-173"), readerLinkTarget("https://scp-wiki.wikidot.com/scp-173"))
        assertEquals(ReaderLink.Image("https://scp-wiki.wdfiles.com/local--files/a/b.PNG"),
            readerLinkTarget("http://scp-wiki.wdfiles.com/local--files/a/b.PNG"))
        assertEquals(ReaderLink.Ignored, readerLinkTarget("javascript:;"))
        assertEquals(ReaderLink.Ignored, readerLinkTarget("intent://evil"))
    }

    @Test
    fun wikidotResourcesAreUpgradedToHttps() {
        assertEquals("<img src=\"https://scp-wiki.wdfiles.com/a.png\"> http://example.com/",
            ReaderHtml.secureLinks("<img src=\"http://scp-wiki.wdfiles.com/a.png\"> http://example.com/"))
    }

    @Test
    fun traditionalConversionLeavesTagsAlone() {
        assertEquals("<a href=\"/国\" title=\"国\">國家</a> 開始",
            ReaderHtml.toTraditional("<a href=\"/国\" title=\"国\">国家</a> 开始"))
        assertEquals("a < b", ReaderHtml.toTraditional("a < b"))
    }

    private val look = ReaderLook(emptyMap(), night = false, serif = false)
    private val frame = ReaderFrame("SCP-173 - 雕像", null, emptyList(), null, null)

    @Test
    fun onlyTheFirstPictureLoadsEagerlyAndKnownSizesAreReserved() {
        val html = """<img src="https://x/avatar.php?a=1"><img src="a.png?x=1&amp;y=2" class="image"><img src="b.png"><img src="c.png" width="20">"""
        assertEquals(
            """<img decoding="async" loading="lazy" src="https://x/avatar.php?a=1">""" +
                """<img decoding="async" data-r width="30" height="40" src="a.png?x=1&amp;y=2" class="image">""" +
                """<img decoding="async" loading="lazy" src="b.png"><img decoding="async" loading="lazy" src="c.png" width="20">""",
            ReaderHtml.images(html, mapOf("a.png?x=1&y=2" to (30 to 40)))
        )
    }

    @Test
    fun articleTextAndScriptsSurviveComposition() {
        val body = "<div id=\"page-content\"><p>正文 ██</p><script>author()</script></div>"
        assertTrue(body in ReaderHtml.compose(ReaderHtml.prepare(body, false), frame, look, false))
    }

    @Test
    fun originalStyleUsesTheAuthorsCssInsteadOfOurs() {
        val author = AuthorStyle(listOf("#page-content{color:red}"))
        val original = ReaderHtml.compose("<p>x</p>", frame, look, false, author = author)
        assertTrue("<style>#page-content{color:red}</style>" in original)
        assertTrue("id=\"main-content\"" in original)
        assertFalse("reader.css" in original)
        val unified = ReaderHtml.compose("<p>x</p>", frame, look, false)
        assertTrue("reader.css" in unified)
        assertFalse("main-content" in unified)
    }

    @Test
    fun onlyPicturesFontsAndStylesGoThroughTheMediaCache() {
        assertTrue(ReaderResources.wanted("https://x/a", "text/css,*/*;q=0.1"))
        assertTrue(ReaderResources.wanted("https://x/a", "image/avif,image/webp,*/*"))
        assertTrue(ReaderResources.wanted("https://x/a.woff2?v=1", "*/*"))
        assertFalse(ReaderResources.wanted("https://x/a.js", "*/*"))
        assertFalse(ReaderResources.wanted("https://x/page", "text/html"))
        assertFalse(ReaderResources.wanted("data:image/png;base64,AA", "image/*"))
    }

    @Test
    fun loginIsRecognisedByTheSessionCookieOnly() {
        assertTrue(isLoggedIn("wikidot_token7=1; WIKIDOT_SESSION_ID=abc"))
        assertFalse(isLoggedIn("wikidot_token7=1"))
        assertFalse(isLoggedIn("WIKIDOT_SESSION_ID="))
    }

    @Test
    fun sharedTextYieldsTheDocumentLink() {
        assertEquals("/scp-173", MainActivity.findLink("看这篇 http://scp-wiki-cn.wikidot.com/scp-173#x 不错"))
        assertEquals("/scp-cn-1000", MainActivity.findLink("$site/scp-cn-1000"))
        assertNull(MainActivity.findLink("https://example.com/scp-173"))
        assertNull(MainActivity.findLink("$site/"))
    }

    @Test
    fun longImagePiecesAreRoundedUp() {
        assertEquals(1, ReaderCapture.divideRoundUp(8000, 8000))
        assertEquals(2, ReaderCapture.divideRoundUp(8001, 8000))
    }
}
