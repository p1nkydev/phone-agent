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
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.telecom.TelecomManager
import android.util.Log
import androidx.annotation.Keep
import java.lang.reflect.InvocationTargetException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * A Shizuku UserService, NOT an Android Service. Only runs tests in a shell (UID 2000)
 * process following a direct UI action and an explicit test consent checkbox.
 * Never stores, streams, or returns raw PCM; no dialer roles or system mode changes.
 */
@Keep
class CallProbeService @Keep constructor(private val appContext: Context?) : ICallProbe.Stub() {
    constructor() : this(null)

    companion object {
        private const val TAG = "PhoneAgentLab"
        private const val SHELL_UID = 2000
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val APP_PACKAGE = "dev.phoneagent.lab"
        private const val GRANTED = PackageManager.PERMISSION_GRANTED
        private const val PSTN_REDIRECT = 1
        private const val USAGE_CALL_ASSISTANT = 17
        private const val METER_MS = 12_000L
        private const val TONE_TIMEOUT_MS = 3_000L
        private const val ROUTE_SHELL_BUILDERS = 0
        private const val ROUTE_MANAGER_HELPERS = 1
        private const val ROUTE_DIRECT_TELEPHONY = 2
        private val PERMISSIONS = listOf(
            "android.permission.CALL_AUDIO_INTERCEPTION",
            "android.permission.CAPTURE_AUDIO_OUTPUT",
            "android.permission.CAPTURE_VOICE_COMMUNICATION_OUTPUT",
            "android.permission.MODIFY_AUDIO_ROUTING",
            "android.permission.MODIFY_PHONE_STATE",
            "android.permission.RECORD_AUDIO",
            "android.permission.READ_PHONE_STATE"
        )
    }

    private val lock = Any()
    private var current: Probe? = null
    @Volatile private var lastStatus = "Ready. No audio operation has started."
    private val ownerUid by lazy {
        requireNotNull(appContext) { "Shizuku UserService context unavailable" }
            .packageManager.getApplicationInfo(APP_PACKAGE, 0).uid
    }
    private val shellContext: Context by lazy {
        check(Process.myUid() == SHELL_UID) { "Start Shizuku via ADB, not root" }
        val context = requireNotNull(appContext) { "Shizuku v13+ with Context constructor is required" }
        ShellAttributionContext(context.createPackageContext(SHELL_PACKAGE, 0))
    }
    private val audio by lazy { requireNotNull(shellContext.getSystemService(AudioManager::class.java)) }
    // ContextWrapper.getSystemService delegates to its base ContextImpl. TelecomManager
    // may then replace that context with the companion application's context.
    // Construct it explicitly with the actual shell attribution instead.
    private val telecom by lazy {
        TelecomManager::class.java.getConstructor(Context::class.java).newInstance(shellContext)
    }

    private class ShellAttributionContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = SHELL_PACKAGE
        override fun getOpPackageName() = SHELL_PACKAGE
        override fun getApplicationContext(): Context = this
        override fun getAttributionTag(): String? = null
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(Process.myUid()).setPackageName(SHELL_PACKAGE).build()
    }

    private class Probe(val owner: IBinder) {
        val cancelled = AtomicBoolean(false)
        @Volatile var thread: Thread? = null
        val death = IBinder.DeathRecipient {
            cancelled.set(true)
            thread?.interrupt()
        }
    }

    private fun checkCaller() {
        check(Binder.getCallingUid() == ownerUid) { "Only the companion UI may use this service" }
    }

    override fun diagnostics(): String {
        checkCaller()
        return asShell {
            buildDiagnostics()
        }
    }

    private fun buildDiagnostics(): String = buildString {
            appendLine("Probe service revision: 2 (explicit shell TelecomManager)")
            appendLine("Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}; ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("UserService UID: ${Process.myUid()} (expected 2000)")
            if (Process.myUid() != SHELL_UID) {
                appendLine("Use wireless debugging / ADB mode. Root is not supported by this lab.")
                return@buildString
            }
            runCatching {
                val context = shellContext
                appendLine("Attribution package: ${context.attributionSource.packageName}")
                appendLine("Application context package: ${context.applicationContext.opPackageName}")
                for (permission in PERMISSIONS) {
                    val granted = context.checkPermission(permission, Process.myPid(), Process.myUid()) == GRANTED
                    appendLine("${permission.substringAfterLast('.')}: ${if (granted) "granted" else "DENIED"}")
                }
                appendLine("AudioManager.mode: ${modeName(audio.mode)} (${audio.mode})")
                appendLine("isPstnCallAudioInterceptable: ${runCatching { interceptable() }.getOrElse { detail(it) }}")
                appendLine("Telecom.isInCall: ${runCatching { telecomInCall() }.getOrElse { detail(it) }}")
                appendLine("Audio devices:")
                audio.getDevices(AudioManager.GET_DEVICES_ALL).forEach {
                    appendLine("  id=${it.id} type=${it.type}${if (it.type == AudioDeviceInfo.TYPE_TELEPHONY) " (TELEPHONY)" else ""} ${if (it.isSource) "source" else "sink"}")
                }
            }.onFailure { appendLine("Diagnostic error: ${detail(it)}") }
        }.trim()

    // Only called after checkCaller(), or from our own test worker. Do not carry
    // an incoming app Binder identity into framework services.
    private inline fun <T> asShell(block: () -> T): T {
        val identity = Binder.clearCallingIdentity()
        return try { block() } finally { Binder.restoreCallingIdentity(identity) }
    }

    override fun status(): String {
        checkCaller()
        return lastStatus
    }

    override fun isRunning(): Boolean {
        checkCaller()
        return synchronized(lock) { current != null }
    }

    override fun startMeter(route: Int, sampleRate: Int, owner: IBinder): String =
        start("Downlink meter", route, sampleRate, owner) { probe ->
            captureMeter(probe, route, sampleRate)
        }

    override fun playTone(route: Int, sampleRate: Int, owner: IBinder): String =
        start("Uplink tone", route, sampleRate, owner) { probe ->
            injectTone(probe, route, sampleRate)
        }

    private fun start(
        title: String,
        route: Int,
        rate: Int,
        owner: IBinder,
        action: (Probe) -> String,
    ): String {
        checkCaller()
        require(route in ROUTE_SHELL_BUILDERS..ROUTE_DIRECT_TELEPHONY)
        require(rate == 8000 || rate == 16000)
        synchronized(lock) {
            if (current != null) return "A test is already running; stop it first."
            try {
                asShell {
                    requireActiveCall()
                    requirePermissions(route)
                }
            } catch (e: Exception) {
                lastStatus = "Blocked: ${detail(e)}"
                return lastStatus
            }
            val test = Probe(owner)
            try {
                owner.linkToDeath(test.death, 0)
            } catch (e: Exception) {
                lastStatus = "UI unavailable: ${detail(e)}"
                return lastStatus
            }
            current = test
            lastStatus = "$title: starting (route=${routeName(route)}, ${rate}Hz)."
            test.thread = Thread({
                try {
                    if (!test.cancelled.get()) lastStatus = action(test)
                    else lastStatus = "$title: cancelled."
                } catch (e: Exception) {
                    lastStatus = if (test.cancelled.get()) "$title: cancelled." else "$title failed: ${detail(e)}"
                    Log.w(TAG, lastStatus)
                } finally {
                    runCatching { owner.unlinkToDeath(test.death, 0) }
                    synchronized(lock) { if (current === test) current = null }
                }
            }, "call-probe").apply { start() }
            return lastStatus
        }
    }

    override fun stop() {
        checkCaller()
        cancel()
    }

    private fun cancel() {
        synchronized(lock) {
            current?.let {
                it.cancelled.set(true)
                it.thread?.interrupt()
                lastStatus = "Stopping..."
            }
        }
    }

    override fun destroy() {
        // Shizuku server terminates its own UserService using a reserved transaction.
        val caller = Binder.getCallingUid()
        check(caller == SHELL_UID || caller == 0 || caller == ownerUid)
        cancel()
        // AudioFlinger will also close this process's resources when it exits.
        Process.killProcess(Process.myPid())
    }

    private fun requirePermissions(route: Int) {
        val needed = if (route == ROUTE_DIRECT_TELEPHONY) {
            listOf("android.permission.CAPTURE_AUDIO_OUTPUT", "android.permission.RECORD_AUDIO")
        } else listOf("android.permission.CALL_AUDIO_INTERCEPTION", "android.permission.RECORD_AUDIO")
        for (p in needed) {
            check(shellContext.checkPermission(p, Process.myPid(), Process.myUid()) == GRANTED) {
                "Shell is missing ${p.substringAfterLast('.')}"
            }
        }
        if (route != ROUTE_DIRECT_TELEPHONY) check(interceptable()) { "Platform reports PSTN audio inaccessible" }
    }

    private fun telecomInCall(): Boolean = asShell {
        telecom.isInCall
    }

    private fun requireActiveCall() {
        // Deliberately excludes normal media, VoIP and ringing modes.
        check(Process.myUid() == SHELL_UID) { "ADB shell is required" }
        check(audio.mode == AudioManager.MODE_IN_CALL) { "Start an answered test SIM call first (MODE_IN_CALL required)" }
        check(telecomInCall()) { "Telecom does not report an ongoing call" }
    }

    private fun continueTest(probe: Probe, deadline: Long): Boolean {
        if (probe.cancelled.get() || SystemClock.elapsedRealtime() >= deadline) return false
        return audio.mode == AudioManager.MODE_IN_CALL && telecomInCall()
    }

    private fun interceptable(): Boolean =
        AudioManager::class.java.getMethod("isPstnCallAudioInterceptable").invoke(audio) as Boolean

    private fun inputFormat(rate: Int) = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
        .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()

    private fun outputFormat(rate: Int) = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()

    private fun inputDevice(): AudioDeviceInfo =
        audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY && it.isSource }
            ?: error("No TELEPHONY input device exposed")

    private fun outputDevice(): AudioDeviceInfo =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_TELEPHONY && it.isSink }
            ?: error("No TELEPHONY output device exposed")

    private fun createRecord(route: Int, rate: Int): AudioRecord {
        val format = inputFormat(rate)
        val record = when (route) {
            ROUTE_MANAGER_HELPERS ->
                AudioManager::class.java.getMethod("getCallDownlinkExtractionAudioRecord", AudioFormat::class.java)
                    .invoke(audio, format) as AudioRecord
            ROUTE_DIRECT_TELEPHONY -> {
                val builder = AudioRecord.Builder()
                    .setContext(shellContext)
                    .setAudioFormat(format)
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_DOWNLINK)
                builder.setBufferSizeInBytes(max(rate / 2,
                    AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                builder.build().also { r ->
                    try {
                        check(r.setPreferredDevice(inputDevice())) { "TELEPHONY input preference rejected" }
                    } catch (e: Exception) {
                        r.release()
                        throw e
                    }
                }
            }
            else -> {
                // Follow the AOSP call redirection attributes, but supply shell identity
                // explicitly; no changes to AudioManager mode or app-ops.
                val attributes = AudioAttributes.Builder()
                hiddenInt(attributes, "setInternalCapturePreset", MediaRecorder.AudioSource.VOICE_DOWNLINK)
                val builder = AudioRecord.Builder().setContext(shellContext).setAudioFormat(format)
                AudioRecord.Builder::class.java.getMethod("setAudioAttributes", AudioAttributes::class.java)
                    .invoke(builder, attributes.build())
                hiddenInt(builder, "setCallRedirectionMode", PSTN_REDIRECT)
                builder.build()
            }
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            error("AudioRecord failed to initialize")
        }
        return record
    }

    private fun createTrack(route: Int, rate: Int): AudioTrack {
        val format = outputFormat(rate)
        val track = when (route) {
            ROUTE_MANAGER_HELPERS ->
                AudioManager::class.java.getMethod("getCallUplinkInjectionAudioTrack", AudioFormat::class.java)
                    .invoke(audio, format) as AudioTrack
            ROUTE_DIRECT_TELEPHONY -> {
                val builder = AudioTrack.Builder()
                    .setContext(shellContext)
                    .setAudioFormat(format)
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(max(rate / 2,
                        AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                builder.build().also { t ->
                    try {
                        check(t.setPreferredDevice(outputDevice())) { "TELEPHONY output preference rejected" }
                    } catch (e: Exception) {
                        t.release()
                        throw e
                    }
                }
            }
            else -> {
                val attributes = AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                hiddenInt(attributes, "setSystemUsage", USAGE_CALL_ASSISTANT)
                val builder = AudioTrack.Builder().setContext(shellContext).setAudioFormat(format)
                    .setAudioAttributes(attributes.build()).setTransferMode(AudioTrack.MODE_STREAM)
                hiddenInt(builder, "setCallRedirectionMode", PSTN_REDIRECT)
                builder.build()
            }
        }
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            error("AudioTrack failed to initialize")
        }
        return track
    }

    private fun captureMeter(probe: Probe, route: Int, rate: Int): String {
        requireActiveCall()
        val record = createRecord(route, rate)
        val samples = ShortArray(rate / 20)
        var frames = 0
        var nonSilent = 0
        var maxPeak = 0
        var maxRms = 0.0
        var routed = "unknown"
        try {
            if (probe.cancelled.get()) return "Downlink cancelled before capture."
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "AudioRecord did not start" }
            val deadline = SystemClock.elapsedRealtime() + METER_MS
            val routeDeadline = SystemClock.elapsedRealtime() + 1_000L
            var nextStatus = 0L
            while (continueTest(probe, deadline)) {
                val count = record.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
                check(count >= 0) { "AudioRecord.read error $count" }
                val device = record.routedDevice
                routed = routeDescription(device)
                if (route == ROUTE_DIRECT_TELEPHONY && device?.type != AudioDeviceInfo.TYPE_TELEPHONY) {
                    // Never count samples from an unintended route, even temporarily.
                    samples.fill(0)
                    check(SystemClock.elapsedRealtime() < routeDeadline) { "Direct input route not verified: $routed" }
                    pause()
                    continue
                }
                if (count > 0) {
                    val level = Pcm.level(samples, count)
                    samples.fill(0)
                    frames += 1
                    if (level.rms >= 0.003) nonSilent += 1
                    maxPeak = max(maxPeak, level.peak)
                    maxRms = max(maxRms, level.rms)
                    if (SystemClock.elapsedRealtime() >= nextStatus) {
                        lastStatus = "Downlink running • rms=${percent(level.rms)} • samples=$count • peak=${level.peak}\n" +
                            "Frames $frames; non-silent $nonSilent; routed $routed"
                        nextStatus = SystemClock.elapsedRealtime() + 250L
                    }
                } else pause()
            }
            val cause = if (probe.cancelled.get()) "stopped" else "finished (timeout or call ended)"
            return "Downlink $cause. Frames $frames; non-silent $nonSilent; max RMS ${percent(maxRms)}; max peak $maxPeak.\n" +
                "Routed: $routed. Ask peer to speak while local side stays silent; nonzero PCM alone is not proof."
        } finally {
            samples.fill(0)
            runCatching { record.stop() }
            runCatching { record.release() }
        }
    }

    private fun injectTone(probe: Probe, route: Int, rate: Int): String {
        requireActiveCall()
        val track = createTrack(route, rate)
        val samples = Pcm.testTone(rate)
        var written = 0
        var routed = "unknown"
        try {
            if (probe.cancelled.get()) return "Uplink cancelled before playback."
            track.play()
            check(track.playState == AudioTrack.PLAYSTATE_PLAYING) { "AudioTrack did not start" }
            val deadline = SystemClock.elapsedRealtime() + TONE_TIMEOUT_MS
            if (route == ROUTE_DIRECT_TELEPHONY) {
                val routeDeadline = SystemClock.elapsedRealtime() + 700L
                // Some HALs only establish routing after silent priming. Never send a
                // real tone until the public routedDevice explicitly reports TELEPHONY.
                val silence = ShortArray(rate / 50)
                while (continueTest(probe, routeDeadline) && track.routedDevice?.type != AudioDeviceInfo.TYPE_TELEPHONY) {
                    val count = track.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
                    check(count >= 0) { "AudioTrack silent priming error $count" }
                    pause()
                }
                check(track.routedDevice?.type == AudioDeviceInfo.TYPE_TELEPHONY) {
                    "Direct output route not verified: ${routeDescription(track.routedDevice)}"
                }
            }
            while (written < samples.size && continueTest(probe, deadline)) {
                val device = track.routedDevice
                routed = routeDescription(device)
                if (route == ROUTE_DIRECT_TELEPHONY) {
                    check(device?.type == AudioDeviceInfo.TYPE_TELEPHONY) { "Direct output route changed" }
                }
                val count = track.write(samples, written, minOf(rate / 50, samples.size - written), AudioTrack.WRITE_NON_BLOCKING)
                check(count >= 0) { "AudioTrack.write error $count" }
                written += count
                if (count == 0) pause()
            }
            // Give queued PCM a chance to drain, within the same bounded test.
            val drainDeadline = minOf(deadline, SystemClock.elapsedRealtime() + 800L)
            while (continueTest(probe, drainDeadline)) pause()
            return "Uplink ${if (probe.cancelled.get()) "stopped" else "finished"}. Wrote $written/${samples.size} generated samples; routed $routed.\n" +
                "Ask peer if they heard two notes. A successful write is not proof of cellular uplink."
        } finally {
            samples.fill(0)
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
        }
    }

    private fun pause() {
        try { Thread.sleep(10) } catch (_: InterruptedException) { /* cancellation checked each iteration */ }
    }

    private fun hiddenInt(target: Any, name: String, value: Int) {
        target.javaClass.getMethod(name, Int::class.javaPrimitiveType!!).invoke(target, value)
    }

    private fun percent(value: Double) = String.format(Locale.US, "%.2f%%", value * 100)
    private fun detail(t: Throwable): String {
        val e = if (t is InvocationTargetException) t.targetException ?: t else t
        return "${e.javaClass.simpleName}: ${e.message.orEmpty()}"
    }

    private fun routeDescription(device: AudioDeviceInfo?) =
        device?.let { "id=${it.id}, type=${it.type}${if (it.type == AudioDeviceInfo.TYPE_TELEPHONY) " TELEPHONY" else ""}" }
            ?: "not reported"

    private fun routeName(route: Int) = when (route) {
        ROUTE_SHELL_BUILDERS -> "shell builders"
        ROUTE_MANAGER_HELPERS -> "platform helpers"
        else -> "direct telephony"
    }

    private fun modeName(mode: Int) = when (mode) {
        AudioManager.MODE_NORMAL -> "NORMAL"
        AudioManager.MODE_RINGTONE -> "RINGTONE"
        AudioManager.MODE_IN_CALL -> "IN_CALL"
        AudioManager.MODE_IN_COMMUNICATION -> "IN_COMMUNICATION"
        else -> "OTHER"
    }
}
