package dev.phoneagent.voice

/** Only fixed, short phase commands go over the 500-token append API.
 * Task, full opening and speech preferences are supplied once at session startup. */
internal enum class LiveCue(val text: String) {
    OPEN_WITH_CONSENT("Say the configured truthful opening and permission question only. Pause for explicit consent. Do not discuss the task yet."),
    OPEN_WITH_TASK("Say the configured truthful opening once, then ask ONE actual question about the authorized task. Listen to the answer."),
    ASK_TASK("Consent has been recorded, or prior agreement mode is active. Ask one short actual question about the authorized task. Do not repeat the opening."),
    WAIT_CONSENT("Wait for explicit verbal consent. Delegate clear consent or refusal. Do not discuss the task yet."),
    NAVIGATE("Listen silently for the next menu or human; delegate press_key or begin_conversation."),
    FAREWELL("Termination accepted. Say only a short natural Ukrainian goodbye. Do not ask questions or delegate. The phone will hang up.")
}

/** Correlate rejected commands without retrying any audio or side-effecting tool. */
internal class LiveInstructions {
    private data class Pending(val phase: String, val cue: LiveCue, val retried: Boolean)
    private val pending = linkedMapOf<String, Pending>()

    sealed interface Recovery {
        data class Retry(val cue: LiveCue) : Recovery
        data object Stale : Recovery
        data object Fatal : Recovery
    }

    fun sent(id: String, phase: String, cue: LiveCue, retried: Boolean) {
        pending[id] = Pending(phase, cue, retried)
        if (pending.size > 16) pending.remove(pending.keys.first())
    }

    fun acknowledged(id: String) { pending.remove(id) }

    fun rejected(id: String, phase: String, code: String): Recovery {
        val command = pending.remove(id) ?: return Recovery.Fatal
        if (code != "invalid_value") return Recovery.Fatal
        if (command.phase != phase) return Recovery.Stale
        if (command.retried) return Recovery.Fatal
        return Recovery.Retry(command.cue)
    }
}
