package dev.phoneagent.domain

import org.junit.Assert.*
import org.junit.Test

class CallProgressTest {
    private fun answeredGate() = ConversationGate(false).apply {
        markQuestionPlayed()
        speechStarted("task-answer")
        committed("task-answer")
    }

    @Test fun noCheckpointBeforeActualReply() {
        val progress = CallProgress()
        val gate = ConversationGate(false)
        gate.markQuestionPlayed()
        assertFalse(progress.record(gate, "Футболка буде готова в понеділок", "Назвала понеділок як дату"))
        assertEquals("Interrupted", progress.interrupted("failed", "Interrupted", "network").summary)
    }

    @Test fun interruptionReturnsFactsWithoutClaimingCompletion() {
        val progress = CallProgress()
        assertTrue(progress.record(answeredGate(), "Футболка буде готова в понеділок", "Назвала понеділок як дату"))
        val result = progress.interrupted("failed", "Interrupted", "realtime_audio_backpressure")
        assertEquals("failed", result.status)
        assertTrue(result.summary.contains("понеділок"))
        assertTrue(result.summary.contains("не підтверджено"))
        assertTrue(result.diagnostics!!.contains("realtime_audio_backpressure"))
    }

    @Test fun newCumulativeCheckpointReplacesOldAndBlankDoesNotErase() {
        val progress = CallProgress()
        val gate = answeredGate()
        assertTrue(progress.record(gate, "Потрібна біла тканина", "Попросила білу тканину"))
        assertTrue(progress.record(gate, "Потрібна біла тканина, пошиття в понеділок", "Назвала понеділок і білу тканину"))
        assertFalse(progress.record(gate, "", ""))
        val result = progress.interrupted("failed", "Interrupted", "network")
        assertTrue(result.summary.contains("біла тканина"))
        assertTrue(result.summary.contains("понеділок"))
        progress.clear()
        assertEquals("Interrupted", progress.interrupted("failed", "Interrupted", "network").summary)
    }

    @Test fun finalResultSurvivesFarewellFailure() {
        val progress = CallProgress()
        val final = CallResult("completed", "Домовилися на понеділок.")
        val result = progress.finish(final, "failed", "Interrupted", "network")
        assertEquals("completed", result.status)
        assertEquals(final.summary, result.summary)
    }

    @Test fun cancellationStaysCancellationEvenWithProgress() {
        val progress = CallProgress()
        progress.record(answeredGate(), "Потрібна біла тканина", "Попросила білу тканину")
        val result = progress.finish(null, "cancelled", "Cancelled", "user")
        assertEquals("cancelled", result.status)
        assertTrue(result.summary.contains("тканина"))
    }
}
