package info.free.scp.data.detail

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SharedWorkTest {
    private var started = 0
    private val answer = CompletableDeferred<String>()

    @Test
    fun simultaneousRequestsShareOneResult() = runTest {
        val work = SharedWork<String>(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))
        val both = List(2) { async { work.get("a") { started++; answer.await() } } }
        runCurrent()
        answer.complete("page")
        assertEquals(listOf("page", "page"), both.map { it.await() })
        assertEquals(1, started)
        // 做完就忘，下次重新取
        work.get("a") { started++; "again" }
        assertEquals(2, started)
    }

    @Test
    fun workStopsOnlyWhenNobodyWaits() = runTest {
        val work = SharedWork<String>(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))
        var cancelled = false
        val load: suspend () -> String = {
            try {
                answer.await()
            } finally {
                cancelled = !answer.isCompleted
            }
        }
        val first = launch { work.get("a", load) }
        val second = launch { work.get("a", load) }
        runCurrent()
        first.cancelAndJoin()
        runCurrent()
        assertFalse(cancelled)
        second.cancelAndJoin()
        runCurrent()
        assertTrue(cancelled)
    }

    @Test
    fun failureReachesEveryoneAndIsNotKept() = runTest {
        val work = SharedWork<String>(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))
        supervisorScope {
            val both = List(2) { async { work.get("a") { answer.await(); throw IOException("offline") } } }
            runCurrent()
            answer.complete("")
            both.forEach { assertTrue(runCatching { it.await() }.exceptionOrNull() is IOException) }
        }
        assertEquals("ok", work.get("a") { "ok" })
    }
}
