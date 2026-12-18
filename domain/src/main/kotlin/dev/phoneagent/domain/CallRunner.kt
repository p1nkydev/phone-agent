package dev.phoneagent.domain

import java.util.concurrent.atomic.AtomicBoolean

/** One explicitly authorized call. The independent shell watchdog still owns hangup safety. */
class CallRunner(private val telephony: TelephonyGateway, private val engine: VoiceEngine,
                 private val clock: MonotonicClock, private val journal: EventJournal) {

    fun execute(client: PhoneCallPort, number: String, task: String, key: String, model: String,
                profile: AssistantProfile, seconds: Int, cancelled: AtomicBoolean,
                update: (String) -> Unit): CallResult {
        val deadline = clock.now() + seconds * 1000L
        var attempt = false
        var voice: PreparedVoice? = null
        var answerAt: Long? = null
        val opening = CallOpening.parse(task)
        var result = CallResult("failed", "Call was not verified.")
        fun stage(code: String) {
            journal.event("call", code)
            if (code == "first_pcm_written") answerAt?.let { journal.metric("answer_to_first_pcm_ms", clock.now() - it) }
            update(code)
        }
        try {
            if (seconds < CallPolicy.MIN_SECONDS || !CallPolicy.allowed(number) || opening.task.isBlank())
                return CallResult("failed", "Invalid call destination, task or duration.", "number_task_or_duration_not_allowed")
            if (cancelled.get()) return CallResult("cancelled", "Cancelled before dialing.")
            stage("validating_number")
            val emergency = try { telephony.isEmergency(number) } catch (e: Exception) {
                journal.failure("call", "emergency_check", e)
                return CallResult("failed", "Android could not verify that the destination is non-emergency. No call made.",
                    "app_emergency_check_${e.javaClass.simpleName}")
            }
            if (emergency) return CallResult("failed", "Emergency destinations are not allowed.", "app_emergency_number")
            if (cancelled.get()) return CallResult("cancelled", "Cancelled before dialing.")
            stage("dialing")
            attempt = true
            val start = client.dial(number, seconds, true)
            result = if (start != "dialing") when (start) {
                "busy" -> CallResult("busy", "Another call is active; no call made.")
                "inspect_phone_manually" -> CallResult("failed", "A phone call may still be active; inspect the Phone app manually.", start)
                else -> CallResult("failed", "Phone could not dial. No verified result.", start)
            } else {
                // Dial was accepted; initiate only the network setup, never read/write
                // PCM or request a spoken response until the shell proves ACTIVE.
                if (!cancelled.get() && clock.now() < deadline) {
                    stage("warming_ai")
                    voice = runCatching {
                        engine.prepare(client, key, model, profile, opening.task, opening.mode, cancelled, deadline, ::stage)
                    }.onFailure { journal.failure("voice", "prewarm_failed", it) }.getOrNull()
                }
                var state = client.state()
                while (state == "dialing" && !cancelled.get() && clock.now() < deadline) {
                    clock.sleep(200)
                    state = client.state()
                }
                when {
                    cancelled.get() -> CallResult("cancelled", "Call cancelled.")
                    state == "active" -> {
                        answerAt = clock.now()
                        stage("opening_audio")
                        if (!client.openAudio()) CallResult("failed", "Verified TELEPHONY audio could not open.", "direct_audio_8k")
                        else if (cancelled.get() || clock.now() >= deadline || client.state() != "active")
                            CallResult(if (cancelled.get()) "cancelled" else "failed", "Call ended before speech.")
                        else {
                            val session = voice ?: engine.prepare(client, key, model, profile, opening.task,
                                opening.mode, cancelled, deadline, ::stage).also { voice = it }
                            session.run()
                        }
                    }
                    state == "no_answer" || state == "dialing" -> CallResult("no_answer", "No verified answer before the deadline.")
                    else -> CallResult("failed", "Could not verify an answered outgoing SIM call.", state)
                }
            }
        } catch (e: Exception) {
            journal.failure("call", "execution", e)
            result = if (cancelled.get()) CallResult("cancelled", "Call cancelled.")
            else CallResult("failed", "Phone call failed before verification.", e.javaClass.simpleName)
        } finally {
            // Close a warmed connection even on no answer/cancellation/route failure.
            runCatching { voice?.close() }.onFailure { journal.failure("voice", "close", it) }
            if (attempt) {
                runCatching { client.stop() }.onFailure { journal.failure("call", "stop", it) }
                var finalState = runCatching { client.state() }.getOrDefault("inspect_phone_manually")
                val until = clock.now() + 6500L
                while (finalState in setOf("active", "dialing", "stopping") && clock.now() < until) {
                    runCatching { clock.sleep(100) }
                    finalState = runCatching { client.state() }.getOrDefault("inspect_phone_manually")
                }
                if (finalState in setOf("active", "dialing", "stopping") || finalState.startsWith("inspect_phone_manually")) {
                    result = CallResult("failed", "Check the Phone app manually — hangup could not be verified. ${result.summary}".take(700), finalState)
                }
            }
        }
        // Only structured counters and fixed status codes enter support logs.
        result.diagnostics?.let { metrics ->
            Regex("PCM8k input=(\\d+) output=(\\d+)").find(metrics)?.let { match ->
                match.groupValues[1].toLongOrNull()?.let { journal.metric("input_samples", it) }
                match.groupValues[2].toLongOrNull()?.let { journal.metric("output_samples", it) }
            }
            for (name in listOf("peer_turns", "task_replies")) {
                Regex("$name=(\\d+)").find(metrics)?.groupValues?.get(1)?.toLongOrNull()?.let {
                    journal.metric(name, it)
                }
            }
            val code = metrics.substringBefore(';').trim()
            if (code in setOf("farewell_not_verified", "direct_audio_8k", "dtmf_not_sent",
                    "live_network_failed", "realtime_network_failed", "opening_audio_incomplete",
                    "task_question_not_verified", "live_question_not_verified", "live_opening_audio_incomplete",
                    "realtime_response_timeout", "inspect_phone_manually") ||
                code.matches(Regex("(live|realtime)_(http|closed)_[0-9]{3,4}"))) {
                journal.event("voice", code)
            }
        }
        journal.event("call", "end_${result.status}")
        return result
    }
}
