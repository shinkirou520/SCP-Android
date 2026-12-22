package info.free.scp.ui.reader

import info.free.scp.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderPageTest {
    private val site = "https://scp-wiki-cn.wikidot.com"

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
