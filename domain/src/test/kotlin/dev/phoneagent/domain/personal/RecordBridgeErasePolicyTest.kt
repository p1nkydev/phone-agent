package dev.phoneagent.domain.personal

import org.junit.Assert.*
import org.junit.Test

class RecordBridgeErasePolicyTest {
    @Test fun eraseWaitsForExpiryEvenAfterReceiverStoppedOrProcessReopened() {
        val before = 1_798_891_200_000L
        val persistedDeadline = RecordBridgeErasePolicy.afterPoll(before, 0)
        assertEquals(before + 360_000L, persistedDeadline)
        assertFalse(RecordBridgeErasePolicy.mayErase(before, persistedDeadline, true))
        assertFalse(RecordBridgeErasePolicy.mayErase(before + 120_000, persistedDeadline, false))
        assertFalse(RecordBridgeErasePolicy.mayErase(persistedDeadline, persistedDeadline, true))
        assertTrue(RecordBridgeErasePolicy.mayErase(persistedDeadline, persistedDeadline, false))
        // A new poll extends the barrier; a backwards clock change cannot shorten it.
        assertEquals(persistedDeadline + 10_000L,
            RecordBridgeErasePolicy.afterPoll(before + 10_000, persistedDeadline))
        assertEquals(persistedDeadline, RecordBridgeErasePolicy.afterPoll(before - 100_000, persistedDeadline))
    }
}
