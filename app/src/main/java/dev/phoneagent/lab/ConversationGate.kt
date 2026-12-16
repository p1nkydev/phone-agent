package dev.phoneagent.lab

/**
 * Completion is a local guard, not a promise that an ASR/model interpretation is correct.
 * The server's distinct committed VAD items and actual question-playback boundary must
 * precede the model's result. IDs/counters live only in this call; no input transcript.
 */
internal class ConversationGate(private val askConsent: Boolean = true) {
    private val speechStarts = mutableMapOf<String, Boolean>()
    private val committed = mutableSetOf<String>()
    private var consentAt: Int? = null
    var questionPlayed = false
        private set
    var taskReplies = 0
        private set
    val peerTurns: Int get() = committed.size
    val hasPendingSpeech: Boolean get() = speechStarts.isNotEmpty()
    val consented: Boolean get() = consentAt != null
    val canDiscussTask: Boolean get() = !askConsent || consented

    fun speechStarted(id: String) {
        if (id.isNotBlank() && id.length <= 128 && speechStarts.size < 4096) {
            speechStarts.putIfAbsent(id, canDiscussTask && questionPlayed)
        }
    }

    fun committed(id: String): Boolean {
        if (id.isBlank() || id.length > 128 || committed.size >= 4096 || id in committed) return false
        // The Realtime server normally supplies started/stopped events before commit.
        // A commit without speech-start is not positive evidence after playback.
        val afterQuestion = speechStarts.remove(id) ?: return false
        committed.add(id)
        if (afterQuestion && canDiscussTask && questionPlayed) taskReplies++
        return true
    }

    fun acceptConsent(evidence: String): Boolean {
        if (!askConsent || consented || peerTurns < 1 || evidence.trim().length < 2) return false
        consentAt = peerTurns
        return true
    }

    fun markQuestionPlayed(): Boolean {
        if (!canDiscussTask) return false
        questionPlayed = true
        return true
    }

    fun resetForTransfer() {
        speechStarts.clear(); committed.clear(); consentAt = null
        clearQuestionPlayed()
    }

    fun clearQuestionPlayed() {
        questionPlayed = false
        taskReplies = 0
    }

    fun completeRejection(summary: String, evidence: String): String? = when {
        !canDiscussTask -> "The person has not given verified consent. Ask for consent and wait for an actual spoken reply."
        !questionPlayed -> "The authorized task question has not finished playing. Ask the actual task question and wait."
        peerTurns < (if (askConsent) 2 else 1) || taskReplies < 1 -> "No distinct peer speech turn occurred after the task question. Wait for the person's actual reply; do not end."
        !concrete(evidence) -> "Provide a concrete task-specific paraphrase of the person's actual answer, not a vague completion claim. Ask a follow-up if needed."
        !concrete(summary) -> "Report the specific result or answer, not merely that the call was completed."
        else -> null
    }

    private fun concrete(value: String): Boolean {
        val text = value.trim().lowercase()
        if (text.length < 10 || text.split(Regex("\\s+")).size < 2) return false
        val generic = listOf(
            "завдання виконано", "дзвінок завершено", "все добре", "успішно завершено",
            "успішно виконано", "отримано відповідь", "відповідь отримано", "співрозмовник відповів",
            "task completed", "call completed", "call finished", "successfully completed", "no further details",
            "отримано результат", "результат отримано", "підтверджено згоду", "співрозмовник погодився",
            "співрозмовник погодилася"
        )
        // Reject bare generic outcomes, including punctuation/case variations. A specific
        // answer (dates, times, yes/no referring to a stated fact) is allowed.
        val normalized = text.replace(Regex("[^\\p{L}\\p{N} ]"), "").trim()
        return generic.none { normalized == it }
    }
}

