package dev.phoneagent.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class CallRunnerTest {
    private class Clock(private val tick: () -> Unit) : MonotonicClock {
        var t = 0L
        override fun now() = t
        override fun sleep(ms: Long) { t += ms; tick() }
    }
    private class Port : PhoneCallPort {
        var dials = 0
        var stops = 0
        var stateValue = "idle"
        var failHangup = false
        var willAnswer = true
        var audioOpens = 0
        var routeOk = true
        var prepares = 0
        var runs = 0
        var closes = 0
        var mode: OpeningMode? = null
        var task: String? = null
        override fun preflight() = "ready"
        override fun diagnostics() = "{}"
        override fun isAlive() = true
        override fun dial(number: String, seconds: Int, nonEmergency: Boolean): String {
            dials++; stateValue = "dialing"; return "dialing"
        }
        override fun state() = stateValue
        override fun openAudio(): Boolean { audioOpens++; return routeOk }
        override fun stop(): String { stops++; if (!failHangup) stateValue = "ended"; return stateValue }
        override fun readPcm() = byteArrayOf()
        override fun writePcm(bytes: ByteArray) = bytes.size
        override fun clearOutput() {}
    }
    private class Journal : EventJournal {
        override fun event(component: String, code: String) {}
        override fun failure(component: String, code: String, error: Throwable) {}
        override fun snapshot() = emptyList<String>()
    }
    private fun run(port: Port, emergency: Boolean = false, unavailable: Boolean = false,
                    cancelled: Boolean = false, engineFailed: Boolean = false, task: String = "Test",
                    voiceResult: CallResult = CallResult("completed", "Test answer")): CallResult {
        val gateway = object : TelephonyGateway {
            override fun connect() = port
            override fun isEmergency(number: String): Boolean {
                if (unavailable) error("not verified")
                return emergency
            }
        }
        val engine = object : VoiceEngine {
            override fun prepare(audio: CallAudio, key: String, model: String, profile: AssistantProfile, task: String,
                                 openingMode: OpeningMode, cancelled: AtomicBoolean, deadline: Long,
                                 update: (String) -> Unit): PreparedVoice {
                assertEquals("dialing", port.stateValue)
                assertEquals(0, port.audioOpens)
                port.prepares++
                port.mode = openingMode
                port.task = task
                return object : PreparedVoice {
                    override fun run(): CallResult {
                        port.runs++
                        assertEquals("active", port.stateValue)
                        assertEquals(1, port.audioOpens)
                        if (engineFailed) error("engine failure")
                        return voiceResult
                    }
                    override fun close() { port.closes++ }
                }
            }
        }
        val clock = Clock {
            if (port.stateValue == "dialing") port.stateValue = if (port.willAnswer) "active" else "no_answer"
        }
        return CallRunner(gateway, engine, clock, Journal()).execute(port, "+380501234567",
            task, "test", VoiceModel.QUALITY.apiName, AssistantProfile(), 120, AtomicBoolean(cancelled)) {}
    }
    @Test fun emergencyAndUnknownNeverDial() {
        val p = Port()
        assertEquals("failed", run(p, emergency = true).status)
        assertEquals("failed", run(p, unavailable = true).status)
        assertEquals(0, p.dials)
        assertEquals(0, p.stops)
    }
    @Test fun cancelledNeverDials() {
        val p = Port()
        assertEquals("cancelled", run(p, cancelled = true).status)
        assertEquals(0, p.dials)
    }
    @Test fun successfulCallStops() {
        val p = Port()
        assertEquals("completed", run(p).status)
        assertEquals(1, p.dials)
        assertEquals(1, p.prepares)
        assertEquals(1, p.runs)
        assertEquals(1, p.closes)
        assertEquals(1, p.stops)
    }
    @Test fun incompleteTaskHangupStillStopsOwnedCall() {
        val p = Port()
        val requested = HangupRequest.result(CallProgress(), "peer_request")
        assertEquals(requested, run(p, voiceResult = requested))
        assertEquals(1, p.stops)
        assertEquals("ended", p.stateValue)
    }
    @Test fun voiceFailureStillStops() {
        val p = Port()
        assertEquals("failed", run(p, engineFailed = true).status)
        assertEquals(1, p.stops)
    }
    @Test fun warmSessionClosedWithoutAnswer() {
        val p = Port().apply { willAnswer = false }
        assertEquals("no_answer", run(p).status)
        assertEquals(1, p.prepares)
        assertEquals(0, p.runs)
        assertEquals(0, p.audioOpens)
        assertEquals(1, p.closes)
    }
    @Test fun warmSessionClosedOnRouteFailure() {
        val p = Port().apply { routeOk = false }
        assertEquals("failed", run(p).status)
        assertEquals(1, p.prepares)
        assertEquals(0, p.runs)
        assertEquals(1, p.closes)
    }
    @Test fun explicitOpeningModeIsPassedSeparatelyFromTask() {
        val p = Port()
        assertEquals("completed", run(p, task = "[DIRECT] Ask how he is").status)
        assertEquals(OpeningMode.DIRECT, p.mode)
        assertEquals("Ask how he is", p.task)
    }
    @Test fun emptyTaskDoesNotDial() {
        val p = Port()
        assertEquals("failed", run(p, task = "[DIRECT]").status)
        assertEquals(0, p.dials)
        assertEquals(0, p.prepares)
    }
    @Test fun unverifiedHangupCannotBeSuccess() {
        val p = Port().apply { failHangup = true }
        assertEquals("failed", run(p).status)
        assertEquals(1, p.stops)
    }
}
