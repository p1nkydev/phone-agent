package dev.phoneagent.domain.personal

import org.junit.Assert.*
import org.junit.Test

class RecordBridgeErasePolicyTest {
    @Test fun eraseWaitsForMonotonicExpiryEvenAfterReceiverStoppedAndWallClockForward() {
        val elapsed = 90_000L
        val barrier = RecordBridgeErasePolicy.afterPoll(elapsed, 4)
        assertEquals(elapsed + 360_000L, barrier.notBeforeElapsedMs)
        assertFalse(RecordBridgeErasePolicy.mayErase(elapsed, barrier, true))
        // Advancing the wall clock does not advance elapsedRealtime or alter the barrier.
        val afterWallClockForward = RecordBridgeErasePolicy.reconcile(barrier, elapsed, 4, false)
        assertEquals(barrier, afterWallClockForward)
        assertFalse(RecordBridgeErasePolicy.mayErase(elapsed, afterWallClockForward, false))
        assertFalse(RecordBridgeErasePolicy.mayErase(elapsed + 120_000L, barrier, false))
        assertFalse(RecordBridgeErasePolicy.mayErase(barrier.notBeforeElapsedMs, barrier, true))
        assertTrue(RecordBridgeErasePolicy.mayErase(barrier.notBeforeElapsedMs, barrier, false))
    }

    @Test fun rebootAndUnknownBootAcrossProcessRestartRequireFreshBarrier() {
        val prior = RecordBridgeErasePolicy.afterPoll(90_000L, 4)
        // The elapsed value can be greater than the old deadline after a different boot.
        val newBoot = RecordBridgeErasePolicy.reconcile(prior, 999_999L, 5, false)!!
        assertEquals(5, newBoot.bootIdentity)
        assertEquals(999_999L + 360_000L, newBoot.notBeforeElapsedMs)
        assertFalse(RecordBridgeErasePolicy.mayErase(999_999L, newBoot, false))
        val unknown = RecordBridgeErasePolicy.reconcile(prior, 999_999L, null, false)!!
        assertNull(unknown.bootIdentity)
        val nextProcess = RecordBridgeErasePolicy.reconcile(unknown, 1_999_999L, null, false)!!
        assertFalse(RecordBridgeErasePolicy.mayErase(1_999_999L, nextProcess, false))
        val sameProcess = RecordBridgeErasePolicy.reconcile(nextProcess, nextProcess.notBeforeElapsedMs, null, true)
        assertEquals(nextProcess, sameProcess)
        assertTrue(RecordBridgeErasePolicy.mayErase(nextProcess.notBeforeElapsedMs, sameProcess, false))
        val regressedElapsed = RecordBridgeErasePolicy.reconcile(prior, 100L, 4, false)!!
        assertEquals(360_100L, regressedElapsed.notBeforeElapsedMs)
        assertFalse(RecordBridgeErasePolicy.mayErase(100L, regressedElapsed, false))
    }
}
