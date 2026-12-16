package dev.phoneagent.lab

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.telephony.TelephonyManager
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import rikka.shizuku.Shizuku
import dev.phoneagent.shellruntime.ShellRuntime
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal object BridgeRuntime {
    val running = mutableStateOf(false)
    val message = mutableStateOf("Receiver is stopped.")
    private val main = Handler(Looper.getMainLooper())
    fun update(active: Boolean, text: String) { main.post { running.value = active; message.value = text } }
}

/** User-started foreground receiver, 20-minute wait for one explicitly armed call. */
class BridgeService : Service() {
    private val cancelled = AtomicBoolean(false)
    @Volatile private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private var args: Shizuku.UserServiceArgs? = null
    private var usingEmbedded = false
    private val owner = Binder()
    @Volatile private var remote: IAgentCall? = null
    @Volatile private var armed = false
    @Volatile private var activeCancel: AtomicBoolean? = null
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (!cancelled.get()) remote = IAgentCall.Stub.asInterface(service)
        }
        override fun onServiceDisconnected(name: ComponentName) {
            remote = null; activeCancel?.set(true); armed = false
        }
    }
    companion object {
        const val ACTION_STOP = "dev.phoneagent.lab.STOP_BRIDGE"
        const val ENABLE_CALLS = "dev.phoneagent.lab.ENABLE_CALLS"
        private const val CHANNEL = "phone_agent_test_bridge"
        private const val ID = 72
        private const val TEST_WINDOW_MS = 20 * 60 * 1000L
        private const val POLL_MS = 8_000L
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (worker != null) return START_NOT_STICKY
        val storage = BridgeStorage(this)
        val credentials = runCatching { storage.credentials() }.getOrNull()
        if (credentials == null) { BridgeRuntime.update(false, "Pair with ChatGPT first."); stopSelf(); return START_NOT_STICKY }
        val key = if (intent?.getBooleanExtra(ENABLE_CALLS, false) == true) runCatching { storage.apiKey() }.getOrNull() else null
        val model = storage.model()
        val profile = storage.profile()
        val embedded = ShellRuntime.binder()
        usingEmbedded = embedded != null
        armed = key != null && (usingEmbedded || shizukuReady())
        try {
            val nm = requireNotNull(getSystemService(NotificationManager::class.java))
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Phone Agent foreground receiver", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, BridgeActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle(if (armed) "Phone Agent • one SIM call armed" else "Phone Agent • diagnostic receiver")
                .setContentText("20-minute wait for a call. Tap Stop to cancel.")
                .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop).build()).build()
            startForeground(ID, notification)
            wakeLock = requireNotNull(getSystemService(PowerManager::class.java)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneAgent:BridgeTest")
            wakeLock?.setReferenceCounted(false)
            wakeLock?.acquire(TEST_WINDOW_MS + if (armed) profile.maxSeconds * 1000L + 60_000L else 0L)
        } catch (_: Exception) {
            BridgeRuntime.update(false, "Could not start foreground receiver."); stopSelf(); return START_NOT_STICKY
        }
        cancelled.set(false)
        if (armed && usingEmbedded) {
            remote = IAgentCall.Stub.asInterface(embedded)
        } else if (armed) {
            val serviceArgs = Shizuku.UserServiceArgs(ComponentName(this, AgentCallService::class.java))
                .daemon(false).processNameSuffix("agent_call").version(9)
            args = serviceArgs
            try { Shizuku.bindUserService(serviceArgs, connection) }
            catch (_: Exception) { armed = false; args = null }
        }
        BridgeRuntime.update(true, "Connecting to private bridge…")
        val deadline = SystemClock.elapsedRealtime() + TEST_WINDOW_MS
        worker = Thread({
            var lastResult = ""
            var failures = 0
            var done = "20-minute receiver window ended."
            try {
                while (!cancelled.get() && SystemClock.elapsedRealtime() < deadline) {
                    try {
                        val locked = requireNotNull(getSystemService(KeyguardManager::class.java)).isDeviceLocked
                        val client = remote
                        val backendReady = if (usingEmbedded) client?.asBinder()?.isBinderAlive == true else shizukuReady()
                        val readiness = if (armed && key != null && client != null && backendReady &&
                            deadline - SystemClock.elapsedRealtime() >= 15_000L)
                            runCatching { client.preflight() }.getOrDefault("shell_unavailable")
                        else if (armed) "waiting_for_shell" else "not_armed"
                        val callReady = readiness == "ready"
                        val result = request(credentials, JSONObject().put("action", "poll").put("locked", locked)
                            .put("call_ready", callReady))
                        failures = 0
                        val command = result.optJSONObject("command")
                        if (command != null && !cancelled.get()) {
                            val commandId = command.getString("id")
                            when (command.optString("type")) {
                                "ping" -> {
                                    val ack = request(credentials, JSONObject().put("action", "ack").put("id", commandId).put("locked", locked))
                                    if (ack.optBoolean("ok")) lastResult = "Last ping acknowledged (${if (locked) "locked" else "unlocked"})"
                                }
                                "call" -> {
                                    if (callReady && client != null && key != null) {
                                        val number = command.optString("number")
                                        val task = command.optString("task").trim()
                                        val expires = command.optLong("expires_at", 0)
                                        if (CallPolicy.allowed(number) && task.isNotEmpty() && task.length <= 1200 &&
                                            expires > System.currentTimeMillis()) {
                                            // Consume local arming BEFORE claiming. Any response loss is
                                            // deliberately treated as no local call; no retry/redial.
                                            armed = false
                                            val claim = request(credentials, JSONObject().put("action", "start_call").put("id", commandId)
                                                .put("max_seconds", profile.maxSeconds))
                                            if (claim.optBoolean("ok")) {
                                                val seconds = minOf(claim.optInt("max_seconds", CallPolicy.DEFAULT_SECONDS),
                                                    profile.maxSeconds)
                                                val output = if (seconds < CallPolicy.MIN_SECONDS) CallResult("failed", "Invalid duration; no call made.")
                                                    else executeCall(credentials, commandId, client, key, model, profile, number, task, seconds)
                                                lastResult = "Call ${output.status}: ${output.summary}" +
                                                    (output.diagnostics?.let { "\nDiagnosis: $it" } ?: "")
                                                BridgeRuntime.update(true, lastResult)
                                                // Retrying the receipt is safe; the server never repeats dialing.
                                                for (attempt in 0..1) {
                                                    val sent = runCatching {
                                                        request(credentials, JSONObject().put("action", "finish_call").put("id", commandId)
                                                            .put("result", output.json())).optBoolean("ok")
                                                    }.getOrDefault(false)
                                                    if (sent) break
                                                    if (attempt == 0) runCatching { Thread.sleep(200) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        BridgeRuntime.update(true, "Online • ${if (locked) "locked" else "unlocked"}\n" +
                            (if (armed) "Call readiness: $readiness (${if (usingEmbedded) "embedded shell" else "Shizuku"})" else "Calls not armed; restart to arm another call.") +
                            "\n${lastResult.ifEmpty { "Waiting for a command." }}")
                    } catch (_: UnpairedException) { done = "Pairing revoked or invalid. Pair again."; break }
                    catch (_: Exception) { failures++; BridgeRuntime.update(true, "Bridge not reachable (attempt $failures). Retrying…") }
                    try { Thread.sleep(POLL_MS) } catch (_: InterruptedException) { break }
                }
            } finally {
                if (!cancelled.get()) { BridgeRuntime.update(false, done); stopSelf() }
            }
        }, "phone-agent-bridge").apply { start() }
        return START_NOT_STICKY
    }

    private fun shizukuReady() = runCatching {
        Shizuku.pingBinder() && Shizuku.getUid() == 2000 &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun executeCall(credentials: DeviceCredentials, id: String, client: IAgentCall, key: String, model: String, profile: AssistantProfile,
                            number: String, task: String, seconds: Int): CallResult {
        val callCancel = AtomicBoolean(cancelled.get())
        activeCancel = callCancel
        val progress = AtomicReference("preparing")
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000L
        val reporter = Executors.newSingleThreadScheduledExecutor()
        fun update(value: String) {
            progress.set(value)
            BridgeRuntime.update(true, "Call: $value\nTap Stop to cancel.")
        }
        // Reporting/cancellation network I/O is isolated from real-time PCM read/write.
        reporter.scheduleWithFixedDelay({
            runCatching {
                val r = request(credentials, JSONObject().put("action", "call_progress").put("id", id)
                    .put("status", progress.get()))
                if (r.optBoolean("cancel_requested") || cancelled.get()) {
                    callCancel.set(true)
                    runCatching { client.stop() }
                }
            }
        }, 0, 2, TimeUnit.SECONDS)
        var result = CallResult("failed", "Call was not verified.")
        var dialAttempt = false
        try {
            if (callCancel.get() || cancelled.get()) return CallResult("cancelled", "Cancelled before dialing.")
            update("validating_number")
            // Check in the real app UID before any privileged operation. Never treat
            // a failure as a safe number; the same exact string is passed to dial().
            if (!CallPolicy.allowed(number)) return CallResult("failed", "Number not allowed.", "number_not_allowed")
            val emergency = try {
                val telephony = requireNotNull(getSystemService(TelephonyManager::class.java))
                telephony.isEmergencyNumber(number) || telephony.isEmergencyNumber("0" + number.substring(4))
            } catch (e: Exception) {
                return CallResult("failed", "Android could not verify that the destination is non-emergency. No call made.",
                    "app_emergency_check_${e.javaClass.simpleName}")
            }
            if (emergency) return CallResult("failed", "Emergency destinations are not allowed.", "app_emergency_number")
            if (callCancel.get() || cancelled.get()) return CallResult("cancelled", "Cancelled before dialing.")
            update("dialing")
            dialAttempt = true
            val start = client.dial(number, seconds, owner, true)
            if (start != "dialing") {
                result = when (start) {
                    "busy" -> CallResult("busy", "Another call is active; no call made.")
                    "inspect_phone_manually" -> CallResult("failed", "A phone call may still be active; inspect the Phone app manually.", start)
                    else -> CallResult("failed", "Phone could not dial. No verified result.", start)
                }
            } else {
                var state = client.state()
                while (state == "dialing" && !callCancel.get() && !cancelled.get() &&
                    SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(200)
                    state = client.state()
                }
                result = when {
                    callCancel.get() || cancelled.get() -> CallResult("cancelled", "Call cancelled.")
                    state == "active" -> {
                        update("opening_audio")
                        if (!client.openAudio()) CallResult("failed", "Verified TELEPHONY audio could not open.", "direct_audio_8k")
                        else if (VoiceModel.fromApiName(model) == VoiceModel.LIVE)
                            LiveCall(client, key, profile, task, callCancel, deadline, ::update).run()
                        else RealtimeCall(client, key, model, profile, task, callCancel, deadline, ::update).run()
                    }
                    state == "no_answer" || state == "dialing" -> CallResult("no_answer", "No verified answer before the deadline.")
                    else -> CallResult("failed", "Could not verify an answered outgoing SIM call.", state)
                }
            }
        } catch (e: Exception) {
            result = if (callCancel.get() || cancelled.get()) CallResult("cancelled", "Call cancelled.")
                else CallResult("failed", "Phone call failed before verification.", e.javaClass.simpleName)
        } finally {
            // Always ask the independent shell watchdog to close audio and hang up only
            // the call ID it established. Don't report confirmed hangup on ambiguity.
            reporter.shutdownNow()
            if (dialAttempt) {
                runCatching { client.stop() }
                var finalState = runCatching { client.state() }.getOrDefault("inspect_phone_manually")
                val wait = SystemClock.elapsedRealtime() + 6500L
                while (finalState in setOf("active", "dialing", "stopping") && SystemClock.elapsedRealtime() < wait) {
                    runCatching { Thread.sleep(100) }
                    finalState = runCatching { client.state() }.getOrDefault("inspect_phone_manually")
                }
                if (finalState in setOf("active", "dialing", "stopping") || finalState.startsWith("inspect_phone_manually")) {
                    result = CallResult("failed", "Check the Phone app manually — hangup could not be verified. ${result.summary}".take(700), finalState)
                    BridgeRuntime.update(true, result.summary)
                }
            }
            activeCancel = null
        }
        return result
    }

    private class UnpairedException : IOException()
    private fun request(credentials: DeviceCredentials, body: JSONObject): JSONObject {
        val endpoint = URL("${BridgeStorage.SITE}/api/device")
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false
            connectTimeout = 7_000; readTimeout = 7_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer ${credentials.deviceToken}")
            setRequestProperty("OAI-Sites-Authorization", "Bearer ${credentials.siteToken}")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code == 401 || code == 403) throw UnpairedException()
            if (code !in 200..299) throw IOException("Bridge HTTP $code")
            val bytes = connection.inputStream.use { it.readNBytes(16385) }
            check(bytes.size <= 16384) { "Response too large" }
            return JSONObject(bytes.toString(Charsets.UTF_8))
        } finally { connection.disconnect() }
    }
    override fun onDestroy() {
        cancelled.set(true); armed = false
        activeCancel?.set(true)
        worker?.interrupt()
        val client = remote
        val serviceArgs = args
        val runningWorker = worker
        // Don't call Binder or wait on the main thread. Give the watchdog time to finish
        // and allow the worker's best-effort result upload before unbinding.
        Thread({
            runCatching { client?.stop() }
            runCatching { runningWorker?.join(8000) }
            if (serviceArgs != null) handler.post {
                runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
            }
        }, "phone-agent-stop").start()
        worker = null; remote = null; args = null
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        BridgeRuntime.update(false, "Receiver stopped. If a call was active, check the Phone app.")
        super.onDestroy()
    }
}
