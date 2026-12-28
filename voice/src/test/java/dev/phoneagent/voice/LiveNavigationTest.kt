package dev.phoneagent.voice

import dev.phoneagent.domain.CallProgress
import dev.phoneagent.domain.ConversationGate
import dev.phoneagent.domain.OpeningMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveNavigationTest {
    @Test fun silentAnswerKeepsOriginalDelay() {
        val nav = LiveNavigation()
        assertFalse(nav.shouldOpen(OpeningMode.AUTO, 0, 100, 1599))
        assertTrue(nav.shouldOpen(OpeningMode.AUTO, 0, 100, 1600))
    }

    @Test fun missedGreetingOpensAfterPause() {
        val nav = LiveNavigation()
        nav.heard(900, "Алло")
        assertFalse(nav.shouldOpen(OpeningMode.AUTO, 0, 100, 2099))
        assertTrue(nav.shouldOpen(OpeningMode.AUTO, 0, 100, 2100))
    }

    @Test fun noisyLineCannotResetAbsoluteDeadline() {
        val nav = LiveNavigation()
        for (t in 100L..5100L step 100L) nav.heard(t)
        assertFalse(nav.shouldOpen(OpeningMode.AUTO, 0, 100, 5099))
        assertTrue(nav.shouldOpen(OpeningMode.AUTO, 0, 100, 5100))
    }

    @Test fun explicitMenuAndTransferKeepWaitingAfterAudio() {
        val nav = LiveNavigation()
        nav.heard(500)
        assertFalse(nav.shouldOpen(OpeningMode.IVR, 0, 0, 20000))
        assertFalse(nav.shouldOpen(OpeningMode.AUTO, 1, 0, 20000))
    }

    @Test fun splitMenuInstructionSuppressesFallback() {
        val nav = LiveNavigation()
        nav.heard(500, "Для з'єднання нат")
        nav.heard(600, "исніть один")
        assertFalse(nav.shouldOpen(OpeningMode.AUTO, 0, 0, 20000))
    }
}

class LiveDisconnectSummaryTest {
    private val gate = ConversationGate(false)
    private val progress = CallProgress()
    private val summary = LiveDisconnectSummary(gate, progress)
    private val facts = "Зустрічає свято вдома, готує салат."

    private fun reply() {
        gate.markQuestionPlayed()
        gate.speechStarted("reply")
        gate.committed("reply")
    }

    @Test fun disconnectRequiresKnownTerminalState() {
        assertTrue(liveCallEnded("ended"))
        assertTrue(liveCallEnded("idle"))
        assertFalse(liveCallEnded("active"))
        assertFalse(liveCallEnded("inspect_phone_manually"))
        assertFalse(liveCallEnded("unknown"))
    }

    @Test fun lateVerifiedResultSurvivesMissingFarewell() {
        reply()
        summary.accept("end_call", "completed", facts, "Готує салат")
        val saved = summary.finish(false, "")
        assertEquals("completed", saved.status)
        assertTrue(saved.summary.contains(facts))
        assertEquals("completed", LiveDisconnectSummary(gate, progress, saved).finish(false, "").status)
        assertEquals("cancelled", summary.finish(true, "").status)
    }

    @Test fun checkpointIsPartialAndCannotBeOverwrittenByRouting() {
        reply()
        summary.accept("record_progress", "", facts, "Готує салат")
        summary.accept("press_key", "completed", "Неприпустима заміна", "Стороння дія")
        val saved = summary.finish(false, "")
        assertEquals("failed", saved.status)
        assertTrue(saved.summary.contains("Частковий"))
        assertTrue(saved.summary.contains(facts))
    }

    @Test fun noReplyCannotBecomeSuccessOrModelError() {
        gate.markQuestionPlayed()
        summary.accept("end_call", "completed", facts, "Готує салат")
        val saved = summary.finish(false, "")
        assertEquals("failed", saved.status)
        assertFalse(saved.summary.contains(facts))
        assertFalse(saved.summary.contains("Помилка GPT-Live"))
    }
}
