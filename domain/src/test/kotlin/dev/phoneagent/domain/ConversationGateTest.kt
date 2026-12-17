package dev.phoneagent.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationGateTest {
    @Test fun pendingSpeechBlocksResponseUntilCommit() {
        val gate = ConversationGate(askConsent = false)
        assertFalse(gate.hasPendingSpeech)
        gate.speechStarted("first")
        assertTrue(gate.hasPendingSpeech)
        assertTrue(gate.committed("first"))
        assertFalse(gate.hasPendingSpeech)
        gate.speechStarted("continuation")
        assertTrue(gate.hasPendingSpeech)
        assertFalse(gate.committed("unrelated"))
        assertTrue(gate.hasPendingSpeech)
        assertTrue(gate.committed("continuation"))
        assertFalse(gate.hasPendingSpeech)
    }

    @Test fun consentAloneNeverCompletesTask() {
        val gate = ConversationGate()
        assertFalse(gate.acceptConsent("Так"))
        gate.speechStarted("consent")
        assertTrue(gate.committed("consent"))
        assertTrue(gate.acceptConsent("Так, згоден"))
        assertNotNull(gate.completeRejection("Працюють до 18:00", "Сказали, що працюють до 18:00"))
        assertTrue(gate.markQuestionPlayed())
        assertFalse(gate.committed("consent"))
        assertNotNull(gate.completeRejection("Працюють до 18:00", "Сказали, що працюють до 18:00"))
    }

    @Test fun priorAgreementModeDoesNotPretendConsentAndStillRequiresAnswer() {
        val gate = ConversationGate(askConsent = false)
        assertFalse(gate.consented)
        assertTrue(gate.canDiscussTask)
        assertNotNull(gate.completeRejection("У нього гарний настрій", "Сказав, що має гарний настрій"))
        gate.speechStarted("early")
        assertTrue(gate.markQuestionPlayed())
        gate.committed("early")
        assertNotNull(gate.completeRejection("У нього гарний настрій", "Сказав, що має гарний настрій"))
        gate.speechStarted("answer")
        gate.committed("answer")
        assertNull(gate.completeRejection("У нього гарний настрій", "Сказав, що має гарний настрій"))
        assertFalse(gate.consented)
    }

    @Test fun onlyDistinctPostQuestionSpeechCanCompleteSpecificAnswer() {
        val gate = ConversationGate()
        gate.speechStarted("consent")
        gate.committed("consent")
        gate.acceptConsent("Так")
        gate.speechStarted("too-early")
        gate.markQuestionPlayed()
        gate.committed("too-early")
        assertNotNull(gate.completeRejection("Працюють до 18:00", "Назвали час 18:00"))
        assertFalse(gate.committed("missing-start"))
        gate.speechStarted("answer")
        assertTrue(gate.committed("answer"))
        assertFalse(gate.committed("answer"))
        assertNotNull(gate.completeRejection("Завдання виконано", "Назвали час 18:00"))
        assertNotNull(gate.completeRejection("Працюють до 18:00", "Дзвінок завершено"))
        assertNull(gate.completeRejection("Працюють до 18:00", "Назвали час 18:00"))
    }
}
