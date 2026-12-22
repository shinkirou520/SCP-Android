package info.free.scp.data.detail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommentParserTest {
    @Test
    fun findsTheDiscussionOfADocument() {
        assertEquals(CommentThread("/forum/t-1084741/scp-173", 523),
            CommentParser.thread("<a href=\"/forum/t-1084741/scp-173\" id=\"discuss-button\">讨论 (523)</a>"))
        assertNull(CommentParser.thread("<a id=\"discuss-button\" href=\"javascript:;\">讨论</a>"))
        assertNull(CommentParser.thread("<p>没有讨论区</p>"))
    }

    @Test
    fun privatePageIsNotAThread() {
        assertFalse(CommentParser.isThread("<div id=\"page-content\">私有内容</div>"))
        assertTrue(CommentParser.isThread(thread))
    }

    @Test
    fun parsesNestedRepliesWithoutQuotedText() {
        val comments = CommentParser.comments(thread)
        assertEquals(listOf("甲", "丙"), comments.map { it.username })
        assertEquals("第一行\n第二行", comments[0].comment)
        assertEquals("01 Jan 2024", comments[0].time)
        assertEquals("乙", comments[0].reply.single().username)
        assertEquals("同意", comments[0].reply.single().comment)
        assertEquals(3, CommentParser.pageCount(thread))
    }

    private fun post(user: String, body: String) = """
        <div class="post"><div class="long"><div class="head"><div class="title">Re: x</div>
        <div class="info"><span class="printuser"><a href="#">$user</a></span> <span class="odate">01 Jan 2024</span></div></div>
        <div class="content">$body</div></div></div>"""

    private val thread = """<div id="thread-container"><div class="pager"><a href="/forum/t-1/p/2">2</a><a href="/forum/t-1/p/3">3</a></div>
        <div id="thread-container-posts">
        <div class="post-container">${post("甲", "<p>第一行<br>第二行</p>")}
          <div class="post-container">${post("乙", "<blockquote><p>第一行</p></blockquote><p>同意</p>")}</div></div>
        <div class="post-container">${post("丙", "<p>路过</p>")}</div></div></div>"""
}
