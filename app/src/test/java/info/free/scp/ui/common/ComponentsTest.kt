package info.free.scp.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComponentsTest {
    @Test
    fun splitsNumberFromName() {
        assertEquals("SCP-CN-3017" to "长夜", splitTitle("SCP-CN-3017 - 长夜"))
        assertEquals("SCP-049-J" to "瘟疫医生", splitTitle("SCP-049-J - 瘟疫医生"))
        assertEquals("SCP-8000" to "", splitTitle("SCP-8000"))
        assertEquals(null to "一个故事", splitTitle("一个故事"))
    }

    @Test
    fun snippetStartsAtTheMostTellingPart() {
        assertEquals("SCP-CN-4398是一类携带有██品牌标识的保鲜膜", cleanSnippet(
            "评分: +26 + – x 项目编号： SCP-CN-4398 项目等级： Safe 特殊收容措施： 存放于储存柜中。 描述： SCP-CN-4398是一类携带有██品牌标识的保鲜膜"))
        assertEquals("SCP-CN-4024 被收容于一个全密闭收容柜中", cleanSnippet(
            "评分: +10 + – x 项目编号： SCP-CN-4024 特殊收容措施： SCP-CN-4024 被收容于一个全密闭收容柜中"))
        assertEquals("1997年的一个故事开头", cleanSnippet("评分: +10 + – x 1997年的一个故事开头"))
    }

    @Test
    fun snippetWithoutReadableTextIsHidden() {
        assertNull(cleanSnippet("评分: 12"))
        assertNull(cleanSnippet("+ 代码 - 代码 / * BLANKSTYLE CSS [ 2021 Wikidot Theme ] By Placeholder McD"))
        assertNull(cleanSnippet(null))
    }
}
