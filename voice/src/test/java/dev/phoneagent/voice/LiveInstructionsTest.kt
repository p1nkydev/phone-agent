package dev.phoneagent.voice

import org.junit.Assert.*
import org.junit.Test

class LiveInstructionsTest {
    @Test fun fixedCuesFitConservativeAppendBudget() {
        // ASCII bytes are a conservative upper bound on the token count.
        LiveCue.entries.forEach { assertTrue(it.text.toByteArray(Charsets.UTF_8).size < 500) }
    }

    @Test fun rejectedInstructionRetriesOnlyOnce() {
        val tracker = LiveInstructions()
        tracker.sent("first", "QUESTION", LiveCue.OPEN_WITH_TASK, false)
        assertEquals(LiveInstructions.Recovery.Retry(LiveCue.OPEN_WITH_TASK),
            tracker.rejected("first", "QUESTION", "invalid_value"))
        tracker.sent("retry", "QUESTION", LiveCue.OPEN_WITH_TASK, true)
        assertEquals(LiveInstructions.Recovery.Fatal, tracker.rejected("retry", "QUESTION", "invalid_value"))
    }

    @Test fun staleConsentCommandDoesNotReopenConsentPhase() {
        val tracker = LiveInstructions()
        tracker.sent("first", "GREETING", LiveCue.OPEN_WITH_CONSENT, false)
        assertEquals(LiveInstructions.Recovery.Stale, tracker.rejected("first", "TASK", "invalid_value"))
    }

    @Test fun unknownOrOtherErrorsAreNotRetried() {
        val tracker = LiveInstructions()
        assertEquals(LiveInstructions.Recovery.Fatal, tracker.rejected("audio", "QUESTION", "invalid_value"))
        tracker.sent("first", "QUESTION", LiveCue.OPEN_WITH_TASK, false)
        assertEquals(LiveInstructions.Recovery.Fatal, tracker.rejected("first", "QUESTION", "rate_limit_exceeded"))
        tracker.sent("acked", "QUESTION", LiveCue.OPEN_WITH_TASK, false)
        tracker.acknowledged("acked")
        assertEquals(LiveInstructions.Recovery.Fatal, tracker.rejected("acked", "QUESTION", "invalid_value"))
    }
}
