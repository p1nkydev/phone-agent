package dev.phoneagent.domain

/**
 * In-memory factual checkpoint, independent of the speech transport. A checkpoint
 * never establishes task completion; only the separately validated final result can.
 */
class CallProgress {
    private var summary: String? = null

    fun record(gate: ConversationGate, facts: String, evidence: String): Boolean {
        if (gate.completeRejection(facts, evidence) != null) return false
        summary = if (facts.contains(evidence, ignoreCase = true)) facts.take(550)
            else "${facts.take(350)} Відповідь співрозмовника: ${evidence.take(165)}"
        return true
    }

    fun clear() { summary = null }

    fun interrupted(status: String, reason: String, diagnostics: String): CallResult {
        val saved = summary
        return CallResult(status, if (saved == null) reason else
            "Частковий підсумок розмови (завершення завдання не підтверджено): $saved".take(700),
            if (saved == null) diagnostics else "partial_result_saved; $diagnostics")
    }

    fun finish(finalResult: CallResult?, status: String, reason: String, diagnostics: String): CallResult =
        if (finalResult != null && status != "cancelled")
            finalResult.copy(diagnostics = "farewell_not_verified; $diagnostics")
        else interrupted(status, reason, diagnostics)
}
