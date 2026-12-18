package dev.phoneagent.domain

/** Ending an owned call is independent of whether the task succeeded. */
object HangupRequest {
    const val TOOL = "hang_up"
    const val INSTRUCTIONS = "You CAN end this real phone call: delegate/call hang_up immediately if the person asks to hang up, declines to continue, or the conversation must stop before the task is verified. The application physically ends the call. Never claim you cannot hang up, never require a completed task or another reply before honoring a stop request. For a verified completed task use end_call. Once either termination is accepted, only a brief goodbye is allowed."

    fun validReason(reason: String) = reason in setOf("peer_request", "refusal", "cannot_continue")

    fun result(progress: CallProgress, reason: String): CallResult {
        val detail = when (reason) {
            "peer_request" -> "Співрозмовник попросив завершити дзвінок."
            "refusal" -> "Співрозмовник відмовився продовжувати розмову."
            else -> "Розмову припинено без підтвердження завдання."
        }
        val partial = progress.interrupted("failed", detail, "hangup_$reason")
        return partial.copy(summary = if (partial.summary == detail) detail else "$detail ${partial.summary}".take(700))
    }

    /** Narrow fallback for direct imperative phrases, not questions, negations,
     * reported speech, or ordinary discussion about phone calls. */
    fun explicitSpeech(text: String): Boolean {
        val normalized = text.lowercase().replace(Regex("[,!.…]"), " ")
            .trim().replace(Regex("\\s+"), " ")
        if ('?' in normalized || normalized.isBlank()) return false
        val phrase = normalized.removePrefix("будь ласка ").removePrefix("пожалуйста ")
            .removePrefix("добре ").removePrefix("так ")
            .removeSuffix(" будь ласка").removeSuffix(" пожалуйста")
        return phrase in setOf(
            "поклади слухавку", "покладіть слухавку", "клади слухавку", "поклади трубку", "клади трубку",
            "заверши дзвінок", "завершіть дзвінок", "заверши виклик", "завершіть виклик",
            "скинь дзвінок", "скидай дзвінок", "завершуй дзвінок", "закінчи дзвінок", "закінчуй розмову",
            "положи трубку", "положите трубку", "заверши звонок", "завершай звонок", "сбрось звонок",
            "hang up", "please hang up", "end the call"
        )
    }
}
