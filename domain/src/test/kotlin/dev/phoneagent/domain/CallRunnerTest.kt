package dev.phoneagent.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class CallRunnerTest {
    private class Clock : MonotonicClock {
        var t = 0L
        override fun now() = t
        override fun sleep(ms: Long) { t += ms }
    }
    private class Port : PhoneCallPort {
        var dials = 0
        var stops = 0
        var stateValue = "idle"
        var failHangup = false
        override fun preflight() = "ready"
        override fun diagnostics() = "{}"
        override fun isAlive() = true
        override fun dial(number: String, seconds: Int, nonEmergency: Boolean): String {
            dials++; stateValue = "active"; return "dialing"
        }
        override fun state() = stateValue
        override fun openAudio() = true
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
                    cancelled: Boolean = false, engineFailed: Boolean = false): CallResult {
        val gateway = object : TelephonyGateway {
            override fun connect() = port
            override fun isEmergency(number: String): Boolean {
                if (unavailable) error("not verified")
                return emergency
            }
        }
        val engine = object : VoiceEngine {
            override fun run(audio: CallAudio, key: String, model: String, profile: AssistantProfile, task: String,
                             cancelled: AtomicBoolean, deadline: Long, update: (String) -> Unit): CallResult {
                if (engineFailed) error("engine failure")
                return CallResult("completed", "Test answer")
            }
        }
        return CallRunner(gateway, engine, Clock(), Journal()).execute(port, "+380501234567",
            "Test", "test", VoiceModel.QUALITY.apiName, AssistantProfile(), 120, AtomicBoolean(cancelled)) {}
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
        assertEquals(1, p.stops)
    }
    @Test fun voiceFailureStillStops() {
        val p = Port()
        assertEquals("failed", run(p, engineFailed = true).status)
        assertEquals(1, p.stops)
    }
    @Test fun unverifiedHangupCannotBeSuccess() {
        val p = Port().apply { failHangup = true }
        assertEquals("failed", run(p).status)
        assertEquals(1, p.stops)
    }
}
