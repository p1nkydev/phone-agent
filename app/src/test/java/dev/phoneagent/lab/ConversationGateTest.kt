package dev.phoneagent.lab

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationGateTest {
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
