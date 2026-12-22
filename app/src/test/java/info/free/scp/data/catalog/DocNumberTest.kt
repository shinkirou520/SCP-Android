package info.free.scp.data.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DocNumberTest {
    @Test
    fun recognisesTheUsualWaysToWriteANumber() {
        mapOf(
            "173" to "/scp-173", "2" to "/scp-002", "0002" to "/scp-002", "SCP-8000" to "/scp-8000", "scp 049" to "/scp-049",
            "cn1000" to "/scp-cn-1000", "SCP-CN-3" to "/scp-cn-003", "1000 cn" to "/scp-cn-1000",
            "173-j" to "/scp-173-j", "cn-049-J" to "/scp-cn-049-j", "711-ex" to "/scp-711-ex"
        ).forEach { (input, link) -> assertEquals(input, link, DocNumber.parse(input)?.link) }
    }

    @Test
    fun rejectsTitlesAndOverlongNumbers() =
        listOf("", "雕像", "scp", "173 雕像", "1234567").forEach { assertNull(it, DocNumber.parse(it)) }

    @Test
    fun plainNumberOffersBothSites() {
        assertEquals(listOf("/scp-173", "/scp-cn-173"), DocNumber.candidates("173").map { it.link })
        assertEquals(listOf("/scp-cn-173"), DocNumber.candidates("cn173").map { it.link })
    }

    @Test
    fun listsAcceptMixedSeparatorsAndDropDuplicates() = assertEquals(
        listOf("/scp-173", "/scp-cn-1000", "/scp-049-j", "/scp-096", "/scp-106"),
        DocNumber.parseList("173、cn 1000，049-j\n096 106;173").map { it.link }
    )
}
