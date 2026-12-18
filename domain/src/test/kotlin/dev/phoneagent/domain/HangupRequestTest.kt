package dev.phoneagent.domain

import org.junit.Assert.*
import org.junit.Test

class HangupRequestTest {
    @Test fun directStopRequestsRecognized() {
        for (phrase in listOf("Поклади слухавку!", "Будь ласка, заверши дзвінок.", "Скидай дзвінок", "Положи трубку")) {
            assertTrue(phrase, HangupRequest.explicitSpeech(phrase))
        }
    }

    @Test fun discussionNegationsAndQuestionsAreNotStopRequests() {
        for (phrase in listOf("Не клади слухавку", "Не поклади слухавку", "Ти можеш покласти слухавку?", "Він сказав поклади слухавку", "Поклади слухавку?", "Поклади слухавку на стіл")) {
            assertFalse(phrase, HangupRequest.explicitSpeech(phrase))
        }
    }

    @Test fun stopDoesNotDependOnTaskEvidence() {
        val result = HangupRequest.result(CallProgress(), "peer_request")
        assertEquals("failed", result.status)
        assertTrue(result.summary.contains("попросив завершити"))
        assertTrue(result.diagnostics!!.contains("hangup_peer_request"))
        assertFalse(HangupRequest.validReason("completed"))
    }

    @Test fun stopPreservesPartialResult() {
        val gate = ConversationGate(false).apply {
            markQuestionPlayed(); speechStarted("reply"); committed("reply")
        }
        val progress = CallProgress()
        assertTrue(progress.record(gate, "Ціна ялинки 5000 грн", "Назвав ціну 5000 гривень"))
        val result = HangupRequest.result(progress, "peer_request")
        assertEquals("failed", result.status)
        assertTrue(result.summary.contains("5000"))
        assertTrue(result.summary.contains("попросив завершити"))
    }
}
