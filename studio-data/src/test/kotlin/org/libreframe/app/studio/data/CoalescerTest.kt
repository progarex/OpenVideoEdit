package org.libreframe.app.studio.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CoalescerTest {
    private fun TestScope.workScope() = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())

    @Test
    fun concurrentJoinsShareOneExecution() = runTest {
        val scope = workScope()
        val coalescer = Coalescer<String, Int>(scope)
        val gate = CompletableDeferred<Unit>()
        var runs = 0

        val first = async { coalescer.join("k") { runs++; gate.await(); 7 } }
        val second = async { coalescer.join("k") { runs++; gate.await(); 8 } }
        runCurrent()
        assertEquals(1, coalescer.activeCount)
        gate.complete(Unit)

        assertEquals(7, first.await())
        assertEquals(7, second.await())
        assertEquals(1, runs)
        assertEquals(0, coalescer.activeCount)
        scope.cancel()
    }

    @Test
    fun differentKeysRunIndependently() = runTest {
        val scope = workScope()
        val coalescer = Coalescer<String, Int>(scope)
        val a = async { coalescer.join("a") { 1 } }
        val b = async { coalescer.join("b") { 2 } }

        assertEquals(1, a.await())
        assertEquals(2, b.await())
        scope.cancel()
    }

    @Test
    fun cancellingOneWaiterKeepsTheSharedWorkAlive() = runTest {
        val scope = workScope()
        val coalescer = Coalescer<String, Int>(scope)
        val gate = CompletableDeferred<Unit>()
        val leaving = async { coalescer.join("k") { gate.await(); 5 } }
        val staying = async { coalescer.join("k") { gate.await(); 6 } }
        runCurrent()

        leaving.cancel()
        runCurrent()
        assertEquals(1, coalescer.activeCount)

        gate.complete(Unit)
        assertEquals(5, staying.await())
        scope.cancel()
    }

    @Test
    fun theLastWaiterLeavingCancelsTheWorkAndALaterJoinStartsAgain() = runTest {
        val scope = workScope()
        val coalescer = Coalescer<String, Int>(scope)
        var cancelledInside = false

        val only = async {
            coalescer.join("k") {
                try {
                    awaitCancellation()
                } catch (e: CancellationException) {
                    cancelledInside = true
                    throw e
                }
            }
        }
        runCurrent()
        assertEquals(1, coalescer.activeCount)

        only.cancel()
        runCurrent()
        assertTrue(cancelledInside)
        assertEquals(0, coalescer.activeCount)

        assertEquals(9, async { coalescer.join("k") { 9 } }.await())
        scope.cancel()
    }
}
