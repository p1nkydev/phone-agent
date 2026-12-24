package dev.phoneagent.voice

import dev.phoneagent.domain.OpeningMode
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
