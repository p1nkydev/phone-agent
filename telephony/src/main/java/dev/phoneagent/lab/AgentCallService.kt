package dev.phoneagent.lab

import dev.phoneagent.domain.CallPolicy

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
 * Embedded shell call service. No credentials, internet I/O or recording
 * here: verified SIM-call PCM travels over bounded Binder calls. Fail closed on route changes,
 * ambiguous Telecom state, peer process death or timeout.
 */
@Keep
class AgentCallService @Keep constructor(private val appContext: Context?) : IAgentCall.Stub() {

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
    private val hangupLock = Any()
    @Volatile private var current: Session? = null
    @Volatile private var status = "idle"
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private class Session(
        val owner: IBinder, val started: Long, val deadline: Long,
        val selectedSim: TelecomLiveParser.SelectedSim
    ) {
        val cancelled = AtomicBoolean(false)
        val death = IBinder.DeathRecipient { cancelled.set(true) }
        // Tentative outgoing identity cannot authorize capture or hangup until the selected
        // SIM account is verified on the same sole live call.
        @Volatile var tentativeId: String? = null
        @Volatile var callId: String? = null
        @Volatile var verifiedAt = 0L
        @Volatile var active = false
        @Volatile var wasActive = false
        @Volatile var finishStatus = "ended"
    }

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
        return "preflight_${step}_${cause.javaClass.simpleName}"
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
        when (val live = checkStep("live_calls") { liveCalls() }) {
            is TelecomLiveParser.Result.Unavailable -> return "telecom_state_unavailable:preflight_${live.shape}"
            is TelecomLiveParser.Result.Calls -> if (live.calls.isNotEmpty()) return "busy"
        }
        return "ready"
    }
    // Read-only: no audio capture, injection or dialing in a diagnostic run.
    override fun diagnostics(): String = authorized {
        val report = org.json.JSONObject().put("uid", Process.myUid())
        val permissions = org.json.JSONObject()
        (PERMISSIONS + listOf("android.permission.CALL_AUDIO_INTERCEPTION",
            "android.permission.CAPTURE_VOICE_COMMUNICATION_OUTPUT", "android.permission.MODIFY_AUDIO_ROUTING")).distinct().forEach { permission ->
            permissions.put(permission.substringAfterLast('.'), runCatching {
                context.checkPermission(permission, Process.myPid(), UID) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false))
        }
        report.put("permissions", permissions)
        report.put("preflight", runCatching { preflightInternal() }.getOrElse(::preflightError))
        report.put("audio_mode", runCatching { audio.mode }.getOrDefault(-1))
        report.put("telephony_input", runCatching { device(true).type == AudioDeviceInfo.TYPE_TELEPHONY }.getOrDefault(false))
        report.put("telephony_output", runCatching { device(false).type == AudioDeviceInfo.TYPE_TELEPHONY }.getOrDefault(false))
        report.put("pstn_interceptable", runCatching {
            AudioManager::class.java.getMethod("isPstnCallAudioInterceptable").invoke(audio) as Boolean
        }.getOrNull() ?: org.json.JSONObject.NULL)
        report.toString()
    }

    override fun preflight(): String = authorized {
        runCatching { preflightInternal() }.getOrElse(::preflightError)
    }

    override fun dial(number: String, seconds: Int, owner: IBinder, verifiedNonEmergency: Boolean): String = authorized {
        synchronized(stateLock) {
            if (!CallPolicy.allowed(number)) return@synchronized "number_not_allowed"
            if (!verifiedNonEmergency) return@synchronized "app_emergency_check_required"
            if (seconds < CallPolicy.MIN_SECONDS) return@synchronized "invalid_deadline"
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
            // Revalidate the exact selected account immediately before dialing; a default
            // SIM change between readiness and execution must not weaken ownership.
            if (runCatching {
                    telecom.getPhoneAccount(account)?.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION)
                }.getOrNull() != true) return@synchronized "default_account_not_SIM"
            val selected = TelecomLiveParser.SelectedSim(
                account.componentName.flattenToString(), account.id, account.userHandle.toString()
            )
            val now = SystemClock.elapsedRealtime()
            val session = Session(owner, now, now + seconds * 1000L, selected)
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
     * Only the live mCalls section is interpreted. Stop reading at its boundary and never
     * store, log or return the dump itself. Android limits the command to two seconds;
     * the pure parser returns only fixed redacted shape diagnostics on failure.
     */
    private fun liveCalls(selected: TelecomLiveParser.SelectedSim? = null): TelecomLiveParser.Result {
        val proc = try {
            java.lang.ProcessBuilder("/system/bin/dumpsys", "-t", "2", "telecom")
                .redirectErrorStream(true).start()
        } catch (e: Exception) {
            return TelecomLiveParser.Result.Unavailable("dump_start_${e.javaClass.simpleName}")
        }
        try {
            return proc.inputStream.bufferedReader().use { reader ->
                TelecomLiveParser.parse(reader.lineSequence(), selected)
            }
        } catch (e: Exception) {
            return TelecomLiveParser.Result.Unavailable("dump_read_${e.javaClass.simpleName}")
        } finally {
            proc.destroyForcibly()
        }
    }

    private fun revokeAudio(s: Session) {
        s.active = false
        s.verifiedAt = 0L
    }

    private fun owned(s: Session, call: TelecomLiveParser.LiveCall): Boolean =
        s.callId != null && call.id == s.callId &&
            call.account == TelecomLiveParser.Account.MATCH && call.isolated && !call.incoming && !call.voip

    private fun monitor(s: Session) {
        var unavailableSince = 0L
        var attempts = 0
        var ambiguitySince = 0L
        try {
            while (current === s) {
                val live = liveCalls(s.selectedSim)
                val now = SystemClock.elapsedRealtime()
                if (live is TelecomLiveParser.Result.Unavailable) {
                    revokeAudio(s)
                    if (unavailableSince == 0L) unavailableSince = now
                    attempts++
                    s.finishStatus = "telecom_state_unavailable:monitor_${live.shape}_try$attempts"
                    // While connecting, tolerate a brief dump format/initialization race.
                    // Once audio was enabled, never resume after an unreadable snapshot.
                    if (s.wasActive || s.cancelled.get() || now >= s.deadline ||
                        attempts >= 3 || now - unavailableSince >= 4_000L) break
                    Thread.sleep(200)
                    continue
                }
                unavailableSince = 0L
                attempts = 0
                val calls = (live as TelecomLiveParser.Result.Calls).calls
                val call = calls.singleOrNull()

                if (calls.size > 1) {
                    revokeAudio(s)
                    s.finishStatus = "ambiguous_call_state:multiple_live_calls"
                    break
                }
                if (call != null) {
                    if (call.incoming || call.voip || call.account == TelecomLiveParser.Account.OTHER) {
                        revokeAudio(s)
                        // An unrelated/incoming/nonselected call may have appeared since
                        // preflight. Never associate or end it.
                        s.finishStatus = "ambiguous_call_state:nonselected_call"
                        break
                    }
                    if (s.tentativeId == null && call.state in TelecomLiveParser.outgoingStates) {
                        s.tentativeId = call.id
                    }
                    if (s.tentativeId != null && call.id != s.tentativeId) {
                        revokeAudio(s)
                        s.finishStatus = "ambiguous_call_state:call_id_changed"
                        break
                    }
                    // The target account may still be null during selection/connecting.
                    // Promotion is possible only after observing the same outgoing ID
                    // and the verified exact default SIM with a non-conference topology.
                    if (s.tentativeId == call.id && call.account == TelecomLiveParser.Account.MATCH &&
                        call.isolated && !call.voip && !call.incoming) s.callId = call.id

                    if (owned(s, call)) {
                        ambiguitySince = 0L
                        // Reject transient active audio without Telecom-confirmed ACTIVE.
                        s.active = call.state == "ACTIVE" && audio.mode == AudioManager.MODE_IN_CALL && telecom.isInCall
                        if (s.active) {
                            s.wasActive = true; s.verifiedAt = now; status = "active"; s.finishStatus = "ended"
                        } else {
                            s.verifiedAt = 0L
                            if (s.wasActive || call.state in setOf("DISCONNECTED", "DISCONNECTING", "ABORTED")) {
                                s.finishStatus = if (s.wasActive) "ended" else "no_answer"
                                break
                            }
                        }
                    } else {
                        revokeAudio(s)
                        if (ambiguitySince == 0L) ambiguitySince = now
                        val shape = "account_${call.account.name.lowercase()}_isolated${if (call.isolated) 1 else 0}_outgoing${if (s.tentativeId != null) 1 else 0}_state_${call.state.lowercase()}"
                        s.finishStatus = "ambiguous_call_state:$shape"
                        // Connecting may momentarily lack a target. If it goes ACTIVE
                        // before any outgoing evidence, never adopt it just for being sole.
                        if (s.wasActive || call.state in setOf("RINGING", "ANSWERED", "ON_HOLD", "HOLDING") ||
                            (call.state == "ACTIVE" && s.tentativeId == null) ||
                            now - ambiguitySince >= 4_000L) break
                    }
                } else {
                    revokeAudio(s)
                    ambiguitySince = 0L
                    if (s.tentativeId != null) {
                        s.finishStatus = if (s.wasActive) "ended" else "no_answer"
                        break
                    }
                }
                if (s.cancelled.get()) {
                    s.finishStatus = "cancelled"
                    // Give a just-requested dial a brief chance to acquire a matching
                    // outgoing call ID; never blindly end a newly-arrived call.
                    if (s.callId != null || now - s.started >= 2200L) break
                }
                if (now >= s.deadline || (!s.wasActive && now - s.started >= 40_000L)) {
                    s.finishStatus = if (s.wasActive) "timeout" else "no_answer"
                    break
                }
                if (!s.wasActive && calls.isEmpty() && now - s.started >= 7_000L && !telecom.isInCall) {
                    s.finishStatus = "no_answer"
                    break
                }
                Thread.sleep(250)
            }
        } catch (e: Exception) {
            s.finishStatus = "telecom_monitor_failed:${e.javaClass.simpleName}"
        } finally {
            revokeAudio(s)
            closeAudio()
            // Never end someone else's incoming, held, emergency or concurrent call.
            val hangup = runCatching { hangupOwned(s) }.getOrDefault(false)
            runCatching { s.owner.unlinkToDeath(s.death, 0) }
            synchronized(stateLock) {
                if (current === s) {
                    current = null
                    status = if (hangup) s.finishStatus else "inspect_phone_manually:${s.finishStatus}"
                }
            }
        }
    }

    private fun hangupOwned(s: Session): Boolean = synchronized(hangupLock) {
        var endRequested = false
        val deadline = SystemClock.elapsedRealtime() + 3_500L
        do {
            val live = liveCalls(s.selectedSim)
            if (live is TelecomLiveParser.Result.Calls) {
                if (live.calls.isEmpty() && !telecom.isInCall) return@synchronized true
                val call = live.calls.singleOrNull() ?: return@synchronized false
                // A transient null target can become available during cleanup; only an
                // already observed outgoing ID with exact matching SIM may be promoted.
                if (s.callId == null && s.tentativeId == call.id &&
                    call.account == TelecomLiveParser.Account.MATCH && call.isolated && !call.incoming && !call.voip)
                    s.callId = call.id
                if (!owned(s, call)) return@synchronized false
                if (call.state in setOf("DISCONNECTED", "DISCONNECTING", "ABORTED")) {
                    // Wait for verified disappearance rather than ending another call.
                } else if (!endRequested && call.state in TelecomLiveParser.outgoingStates + "ACTIVE") {
                    @Suppress("DEPRECATION")
                    val accepted = telecom.endCall()
                    if (!accepted && telecom.isInCall) return@synchronized false
                    endRequested = true
                } else if (!endRequested) return@synchronized false
            }
            Thread.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        return@synchronized false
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
