package info.free.scp.ui.nav

import androidx.compose.runtime.mutableStateOf
import androidx.navigation3.runtime.NavKey
import info.free.scp.data.catalog.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NavigatorTest {
    private val navigator = Navigator(Tab.entries.associateWith { mutableListOf<NavKey>(it.root) }, mutableStateOf(Tab.HOME))
    private val readers get() = navigator.current.filterIsInstance<Route.Reader>().map { it.link }

    @Test
    fun choosingFromTheListReplacesTheOpenDocument() {
        navigator.push(Route.DocList(Category.SERIES))
        navigator.openFromList("/scp-002", "")
        navigator.openLinked("/scp-003")
        navigator.openFromList("/scp-004", "")
        assertEquals(listOf("/scp-004"), readers)
        navigator.openFromList("/SCP-004", "") // 点已经打开的那篇，不重新加载
        assertEquals(listOf("/scp-004"), readers)
    }

    @Test
    fun linksInsideADocumentStackUpAndReturn() {
        navigator.openLinked("/scp-002")
        navigator.openLinked("/scp-003")
        navigator.openLinked("/scp-002")
        assertEquals(listOf("/scp-002", "/scp-003", "/scp-002"), readers)
        navigator.back()
        assertEquals(listOf("/scp-002", "/scp-003"), readers)
    }

    @Test
    fun previousAndNextDoNotGrowTheStack() {
        navigator.openLinked("/scp-002")
        navigator.replaceReader("/scp-003", "")
        assertEquals(listOf("/scp-003"), readers)
    }

    @Test
    fun tabsKeepTheirStacksAndBackReturnsHome() {
        navigator.select(Tab.BROWSE)
        navigator.push(Route.Tags)
        navigator.select(Tab.ME)
        navigator.select(Tab.BROWSE)
        assertEquals(listOf(Route.Browse, Route.Tags), navigator.current)
        navigator.select(Tab.BROWSE)
        assertEquals(listOf<NavKey>(Route.Browse), navigator.current)
        navigator.back()
        assertEquals(Tab.HOME, navigator.tab)
    }

    @Test
    fun leavingTheReaderEndsExpandedMode() {
        navigator.openLinked("/scp-002")
        navigator.readerExpanded = true
        navigator.back()
        assertFalse(navigator.readerExpanded)
    }
}
