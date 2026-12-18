package dev.phoneagent.domain

import java.util.concurrent.atomic.AtomicBoolean

data class DeviceCredentials(val deviceId: String, val deviceToken: String, val siteToken: String) {
    override fun toString() = "DeviceCredentials(redacted)"
}

interface SettingsRepository {
    fun beginPairing(): String
    fun acceptPairing(code: String)
    fun credentials(): DeviceCredentials?
    fun saveApiKey(key: String)
    fun apiKey(): String?
    fun model(): String
    fun profile(): AssistantProfile
    /** Persist the profile and the selected model together, before reporting success. */
    fun saveAssistant(profile: AssistantProfile, model: String)
    fun forgetApiKey()
    fun forget()
}

data class CallResult(val status: String, val summary: String, val diagnostics: String? = null)

interface CallAudio {
    fun state(): String
    fun readPcm(): ByteArray
    fun writePcm(bytes: ByteArray): Int
    fun clearOutput()
}

/** A connection can be warmed during ringing. Only run() may touch telephone PCM,
 * and only after a verified active call and verified audio routes.
 */
interface PreparedVoice : AutoCloseable {
    fun run(): CallResult
    override fun close()
}

interface VoiceEngine {
    fun prepare(audio: CallAudio, key: String, model: String, profile: AssistantProfile, task: String,
                openingMode: OpeningMode, cancelled: AtomicBoolean, deadline: Long,
                update: (String) -> Unit): PreparedVoice
}

data class CallHistoryEntry(val timeMillis: Long, val durationSeconds: Long, val model: String,
                            val status: String, val summary: String, val localTest: Boolean)
interface HistoryRepository {
    fun entries(): List<CallHistoryEntry>
    fun append(entry: CallHistoryEntry)
    fun clear()
}

/** Event codes are controlled by the application, never by a peer/network payload. */
interface EventJournal {
    fun event(component: String, code: String)
    fun failure(component: String, code: String, error: Throwable)
    fun metric(name: String, value: Long) {}
    fun snapshot(): List<String>
}

interface PhoneCallPort : CallAudio {
    fun preflight(): String
    fun diagnostics(): String
    fun dial(number: String, seconds: Int, nonEmergency: Boolean): String
    fun openAudio(): Boolean
    fun stop(): String
    fun isAlive(): Boolean
}

interface TelephonyGateway {
    fun connect(): PhoneCallPort?
    /** Throws if Android cannot establish the number is non-emergency. */
    fun isEmergency(number: String): Boolean
}

interface MonotonicClock {
    fun now(): Long
    fun sleep(ms: Long)
}
