package dev.phoneagent.data

import android.content.Context
import dev.phoneagent.domain.EventJournal
import java.time.Instant

/** Bounded persistent journal. App event codes only; no arbitrary payloads, exception messages,
 * transcripts, phone numbers, identifiers, or HTTP headers. */
class LocalJournal(context: Context) : EventJournal {
    private val prefs = context.getSharedPreferences("phone_agent_diagnostics_v1", Context.MODE_PRIVATE)
    private val lock = Any()
    override fun event(component: String, code: String) = append("${safe(component)} ${safe(code)}")
    override fun failure(component: String, code: String, error: Throwable) {
        val frames = error.stackTrace.take(12).joinToString(" ") {
            "${safe(it.className)}.${safe(it.methodName)}:${it.lineNumber}"
        }
        append("${safe(component)} ${safe(code)} ${safe(error.javaClass.simpleName)} $frames")
    }
    override fun metric(name: String, value: Long) {
        if (name in setOf("input_samples", "output_samples", "peer_turns", "task_replies", "call_duration_ms", "answer_to_first_pcm_ms")) {
            append("call metric_$name=$value")
        }
    }
    private fun safe(value: String): String = if (value.length in 1..120 &&
        value.matches(Regex("[A-Za-z0-9_.:\\-]+")) && !Regex("[0-9]{6,}").containsMatchIn(value)) value else "redacted"
    private fun append(value: String) {
        synchronized(lock) {
            val rows = (snapshot() + "${Instant.now()} $value").takeLast(250)
            prefs.edit().putString("events", rows.joinToString("\n").takeLast(96000)).apply()
        }
    }
    override fun snapshot(): List<String> = prefs.getString("events", "").orEmpty().lineSequence()
        .filter { it.isNotBlank() }.take(250).toList()
}
