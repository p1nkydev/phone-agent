package dev.phoneagent.lab

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.annotation.Keep
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * Shizuku UserService, separate from manual probes. No credentials, internet I/O or recording
 * here: verified SIM-call PCM travels over bounded Binder calls. Fail closed on route changes,
 * ambiguous Telecom state, peer process death or timeout.
 */
@Keep
class AgentCallService @Keep constructor(private val appContext: Context?) : IAgentCall.Stub() {
    constructor() : this(null)

    companion object {
        private const val SHELL = "com.android.shell"
        private const val APP = "dev.phoneagent.lab"
        private const val UID = 2000
        private val PERMISSIONS = listOf(
            "android.permission.CALL_PHONE", "android.permission.READ_PHONE_STATE",
            "android.permission.MODIFY_PHONE_STATE", "android.permission.CAPTURE_AUDIO_OUTPUT",
            "android.permission.RECORD_AUDIO", "android.permission.DUMP"
        )
    }

    private val ownerUid by lazy {
        requireNotNull(appContext).packageManager.getApplicationInfo(APP, 0).uid
    }
    private val context: Context by lazy {
        check(Process.myUid() == UID)
        object : ContextWrapper(requireNotNull(appContext).createPackageContext(SHELL, 0)) {
            override fun getPackageName() = SHELL
            override fun getOpPackageName() = SHELL
            override fun getApplicationContext(): Context = this
            override fun getAttributionTag(): String? = null
            override fun getAttributionSource(): AttributionSource =
                AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build()
        }
    }
    // Match the explicitly attributed TelecomManager proven in CallProbeService revision 2.
    // ContextWrapper.getSystemService delegates to ContextImpl and the manager may
    // retain dev.phoneagent.lab, which does not belong to shell UID 2000.
    private val telecom by lazy {
        TelecomManager::class.java.getConstructor(Context::class.java).newInstance(context)
    }
    private val audio by lazy { requireNotNull(context.getSystemService(AudioManager::class.java)) }

    private val stateLock = Any()
    private val audioLock = Any()
    @Volatile private var current: Session? = null
    @Volatile private var status = "idle"
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private class Session(val owner: IBinder, val started: Long, val deadline: Long) {
        val cancelled = AtomicBoolean(false)
        val death = IBinder.DeathRecipient { cancelled.set(true) }
        @Volatile var callId: String? = null
        @Volatile var verifiedAt = 0L
        @Volatile var active = false
        @Volatile var wasActive = false
        @Volatile var finishStatus = "ended"
    }
    private data class LiveCall(val id: String, val state: String, val normalSim: Boolean)

    private inline fun <T> authorized(block: () -> T): T {
        check(Binder.getCallingUid() == ownerUid) { "Untrusted Binder caller" }
        val identity = Binder.clearCallingIdentity()
        try { return block() } finally { Binder.restoreCallingIdentity(identity) }
    }
    private class PreflightFailure(val step: String, cause: Throwable) : RuntimeException(cause)

    private inline fun <T> checkStep(step: String, block: () -> T): T =
        try { block() } catch (e: Exception) {
            throw PreflightFailure(step, if (e is InvocationTargetException) e.targetException ?: e else e)
        }

    // Preflight has no recipient/number; the message is shown locally for diagnosis.
    private fun preflightError(e: Throwable): String {
        val step = (e as? PreflightFailure)?.step ?: "unknown"
        val cause = if (e is PreflightFailure) e.cause ?: e else e
        val reason = cause.message.orEmpty().replace(Regex("[\\r\\n\\t]"), " ").take(150)
        return "preflight_${step}_${cause.javaClass.simpleName}" +
            if (reason.isBlank()) "" else ": $reason"
    }

    private fun preflightInternal(): String {
        if (Process.myUid() != UID) return "adb_shell_required"
        if (current != null) return "busy"
        for (permission in PERMISSIONS) {
            if (checkStep("permission_${permission.substringAfterLast('.')}") {
                    context.checkPermission(permission, Process.myPid(), UID)
                } != PackageManager.PERMISSION_GRANTED)
                return "missing_${permission.substringAfterLast('.')}"
        }
        val manager = checkStep("telecom_init") { telecom }
        if (checkStep("isInCall") { manager.isInCall } ||
            checkStep("audio_mode") { audio.mode } == AudioManager.MODE_IN_CALL) return "busy"
        val account = checkStep("default_SIM") { manager.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL) }
            ?: return "select_default_SIM"
        if (checkStep("phone_account") { manager.getPhoneAccount(account)?.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION) } != true)
            return "default_account_not_SIM"
        // Require recognizable live-call section before placing anything.
        val calls = checkStep("live_calls") { liveCalls() } ?: return "telecom_state_unavailable"
        if (calls.isNotEmpty()) return "busy"
        return "ready"
    }
    override fun preflight(): String = authorized {
        runCatching { preflightInternal() }.getOrElse(::preflightError)
    }

    override fun dial(number: String, seconds: Int, owner: IBinder, verifiedNonEmergency: Boolean): String = authorized {
        synchronized(stateLock) {
            if (!CallPolicy.allowed(number)) return@synchronized "number_not_allowed"
            if (!verifiedNonEmergency) return@synchronized "app_emergency_check_required"
            if (seconds !in 10..CallPolicy.MAX_SECONDS) return@synchronized "invalid_deadline"
            val pre = runCatching { preflightInternal() }.getOrElse(::preflightError)
            if (pre != "ready") return@synchronized pre
            // The UID-checked companion already performed the authoritative non-emergency
            // check in its normal app process. Some Android builds reject this API
            // for com.android.shell even though Telecom itself is permitted.
            // If the shell can classify the number, never override a positive result.
            val shellEmergency = runCatching {
                val telephony = requireNotNull(context.getSystemService(TelephonyManager::class.java))
                telephony.isEmergencyNumber(number)
            }.getOrNull()
            if (shellEmergency == true) return@synchronized "shell_emergency_number"
            val account = try { telecom.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL) } catch (e: Exception) {
                return@synchronized "default_SIM_${e.javaClass.simpleName}"
            } ?: return@synchronized "select_default_SIM"
            val now = SystemClock.elapsedRealtime()
            val session = Session(owner, now, now + seconds * 1000L)
            try { owner.linkToDeath(session.death, 0) } catch (_: Exception) { return@synchronized "owner_unavailable" }
            current = session
            status = "dialing"
            try {
                check(!session.cancelled.get() && !telecom.isInCall)
                telecom.placeCall(Uri.fromParts("tel", number, null), Bundle().apply {
                    putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account)
                    putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, false)
                })
            } catch (e: Exception) {
                current = null
                runCatching { owner.unlinkToDeath(session.death, 0) }
                status = if (runCatching { telecom.isInCall }.getOrDefault(true)) "inspect_phone_manually" else "dial_${e.javaClass.simpleName}"
                return@synchronized status
            }
            Thread({ monitor(session) }, "phone-agent-call-watchdog").start()
            "dialing"
        }
    }

    /**
     * AOSP dumpsys telecom: parse ONLY the live mCalls block, never historical calls, numbers,
     * account identifiers, transcripts or event logs. The dump process is stopped after that
     * block. A vendor format change must fail closed; isInCall alone cannot establish answer.
     */
    private fun liveCalls(): List<LiveCall>? {
        val proc = java.lang.ProcessBuilder("/system/bin/dumpsys", "-t", "1", "telecom")
            .redirectErrorStream(true).start()
        try {
            proc.inputStream.bufferedReader().use { reader ->
                var baseIndent = -1
                val calls = mutableListOf<LiveCall>()
                repeat(2500) {
                    val line = reader.readLine() ?: return if (baseIndent >= 0) calls else null
                    val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) line.length else it }
                    val trimmed = line.trim()
                    if (baseIndent < 0) {
                        if (trimmed == "mCalls:") baseIndent = indent
                    } else if (trimmed.isNotEmpty()) {
                        if (indent <= baseIndent) return calls
                        val match = Regex("^\\[Call id=([^, ]+), state=([A-Z_]+),").find(trimmed) ?: return null
                        val normal = trimmed.contains("com.android.phone") &&
                            trimmed.contains("voip=false") && trimmed.contains("childs(0)") &&
                            trimmed.contains("has_parent(false)")
                        calls.add(LiveCall(match.groupValues[1], match.groupValues[2], normal))
                        if (calls.size > 4) return null
                    }
                }
            }
            return null
        } finally { proc.destroyForcibly() }
    }

    private fun monitor(s: Session) {
        try {
            while (current === s) {
                val now = SystemClock.elapsedRealtime()
                val calls = runCatching { liveCalls() }.getOrNull()
                if (calls == null) {
                    s.finishStatus = "telecom_state_unavailable"
                    break
                }
                val call = calls.singleOrNull()
                if (s.callId == null && call != null && call.normalSim &&
                    call.state in setOf("CONNECTING", "DIALING", "SELECT_PHONE_ACCOUNT")) {
                    s.callId = call.id
                }
                if (s.callId != null && call != null && call.id == s.callId && call.normalSim) {
                    s.active = call.state == "ACTIVE" && audio.mode == AudioManager.MODE_IN_CALL && telecom.isInCall
                    if (s.active) { s.wasActive = true; s.verifiedAt = now; status = "active" }
                    else {
                        s.verifiedAt = 0
                        if (s.wasActive || call.state in setOf("DISCONNECTED", "DISCONNECTING", "ABORTED")) break
                    }
                } else {
                    s.active = false
                    s.verifiedAt = 0
                    if (s.callId != null || calls.isNotEmpty()) {
                        s.finishStatus = if (s.wasActive && calls.isEmpty()) "ended" else "ambiguous_call_state"
                        break
                    }
                }
                if (s.cancelled.get()) {
                    s.finishStatus = "cancelled"
                    // Give a just-requested dial a moment to acquire its outgoing call ID.
                    if (s.callId != null || now - s.started >= 2200L) break
                }
                if (now >= s.deadline || (!s.wasActive && now - s.started >= 40_000L)) {
                    s.finishStatus = if (s.wasActive) "timeout" else "no_answer"
                    break
                }
                if (!s.wasActive && calls.isEmpty() && now - s.started >= 5_000L && !telecom.isInCall) {
                    s.finishStatus = "no_answer"
                    break
                }
                Thread.sleep(350)
            }
        } catch (_: Exception) { s.finishStatus = "telecom_monitor_failed" }
        finally {
            s.active = false
            s.verifiedAt = 0
            closeAudio()
            // Never end someone else's incoming, held, emergency or concurrent call.
            val hangup = runCatching { hangupOwned(s) }.getOrDefault(false)
            runCatching { s.owner.unlinkToDeath(s.death, 0) }
            synchronized(stateLock) {
                if (current === s) {
                    current = null
                    status = if (hangup) s.finishStatus else "inspect_phone_manually"
                }
            }
        }
    }

    private fun hangupOwned(s: Session): Boolean {
        if (!telecom.isInCall) return true
        val calls = liveCalls() ?: return false
        val call = calls.singleOrNull() ?: return false
        if (call.id != s.callId || !call.normalSim || call.state !in setOf("CONNECTING", "DIALING", "ACTIVE", "SELECT_PHONE_ACCOUNT")) return false
        @Suppress("DEPRECATION")
        return telecom.endCall() || !telecom.isInCall
    }

    private fun active(): Boolean {
        val s = current ?: return false
        return s.active && !s.cancelled.get() && SystemClock.elapsedRealtime() < s.deadline &&
            SystemClock.elapsedRealtime() - s.verifiedAt < 1800L &&
            audio.mode == AudioManager.MODE_IN_CALL && telecom.isInCall
    }
    override fun state(): String = authorized { status }

    private fun device(input: Boolean): AudioDeviceInfo = audio.getDevices(
        if (input) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS
    ).firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY && (if (input) it.isSource else it.isSink) }
        ?: error("Telephony route absent")

    // Matches the direct route probe at the tested 8 kHz rate. Only verified TELEPHONY
    // is accepted. Never fall back to microphone or a conventional speaker.
    override fun openAudio(): Boolean = authorized {
        synchronized(audioLock) {
            if (!active()) return@synchronized false
            closeAudio()
            try {
                val rate = CallPolicy.PCM_RATE
                val rec = AudioRecord.Builder().setContext(context)
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_DOWNLINK)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                    .setBufferSizeInBytes(max(rate / 2, AudioRecord.getMinBufferSize(rate,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT))).build()
                record = rec
                check(rec.state == AudioRecord.STATE_INITIALIZED && rec.setPreferredDevice(device(true)))
                val out = AudioTrack.Builder().setContext(context)
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(max(rate / 4, AudioTrack.getMinBufferSize(rate,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT))).build()
                track = out
                check(out.state == AudioTrack.STATE_INITIALIZED && out.setPreferredDevice(device(false)))
                rec.startRecording()
                out.play()
                check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING && out.playState == AudioTrack.PLAYSTATE_PLAYING)
                val silent = ByteArray(rate / 25)
                val trash = ByteArray(rate / 25)
                val until = SystemClock.elapsedRealtime() + 1500L
                while (active() && SystemClock.elapsedRealtime() < until) {
                    rec.read(trash, 0, trash.size, AudioRecord.READ_NON_BLOCKING)
                    out.write(silent, 0, silent.size, AudioTrack.WRITE_NON_BLOCKING)
                    trash.fill(0)
                    if (rec.routedDevice?.type == AudioDeviceInfo.TYPE_TELEPHONY &&
                        out.routedDevice?.type == AudioDeviceInfo.TYPE_TELEPHONY) return@synchronized true
                    Thread.sleep(10)
                }
                closeAudio()
                false
            } catch (_: Exception) { closeAudio(); false }
        }
    }
    override fun readPcm(): ByteArray = authorized {
        synchronized(audioLock) {
            check(active())
            val rec = requireNotNull(record)
            check(rec.routedDevice?.type == AudioDeviceInfo.TYPE_TELEPHONY)
            val data = ByteArray(CallPolicy.PCM_RATE / 25)
            val n = rec.read(data, 0, data.size, AudioRecord.READ_NON_BLOCKING)
            if (n < 0 || n % 2 != 0 || !active() || rec.routedDevice?.type != AudioDeviceInfo.TYPE_TELEPHONY) {
                data.fill(0); error("Downlink route/read lost")
            }
            data.copyOf(n).also { data.fill(0) }
        }
    }
    override fun writePcm(bytes: ByteArray): Int = authorized {
        synchronized(audioLock) {
            check(active() && bytes.size <= 320 && bytes.size % 2 == 0)
            val out = requireNotNull(track)
            check(out.routedDevice?.type == AudioDeviceInfo.TYPE_TELEPHONY)
            val n = out.write(bytes, 0, bytes.size, AudioTrack.WRITE_NON_BLOCKING)
            check(n >= 0 && n % 2 == 0)
            n
        }
    }
    override fun clearOutput() = authorized {
        synchronized(audioLock) {
            track?.let { t -> t.pause(); t.flush(); if (active()) t.play() }
            Unit
        }
    }
    private fun closeAudio() {
        synchronized(audioLock) {
            record?.let { runCatching { it.stop() }; runCatching { it.release() } }
            track?.let { runCatching { it.pause() }; runCatching { it.flush() }; runCatching { it.release() } }
            record = null; track = null
        }
    }
    override fun stop(): String = authorized {
        val s = current ?: return@authorized status
        s.cancelled.set(true)
        closeAudio()
        // Watchdog performs only the verified, owned-call hangup.
        "stopping"
    }
    override fun destroy() {
        check(Binder.getCallingUid() in setOf(UID, 0, ownerUid))
        val identity = Binder.clearCallingIdentity()
        try {
            current?.let { s ->
                s.cancelled.set(true)
                closeAudio()
                runCatching { hangupOwned(s) }
            }
        } finally {
            Binder.restoreCallingIdentity(identity)
            Process.killProcess(Process.myPid())
        }
    }
}
