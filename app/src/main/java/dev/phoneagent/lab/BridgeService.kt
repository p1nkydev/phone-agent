package dev.phoneagent.lab

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

internal object BridgeRuntime {
    val running = mutableStateOf(false)
    val message = mutableStateOf("Test receiver is stopped.")
    private val main = Handler(Looper.getMainLooper())
    fun update(active: Boolean, text: String) { main.post { running.value = active; message.value = text } }
}

/** Explicitly started, bounded diagnostic session. It cannot dial or access call audio. */
class BridgeService : Service() {
    private val cancelled = AtomicBoolean(false)
    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    companion object {
        const val ACTION_STOP = "dev.phoneagent.lab.STOP_BRIDGE"
        private const val CHANNEL = "phone_agent_test_bridge"
        private const val ID = 72
        private const val TEST_WINDOW_MS = 20 * 60 * 1000L
        private const val POLL_MS = 8_000L
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (worker != null) return START_NOT_STICKY
        val credentials = runCatching { BridgeStorage(this).credentials() }.getOrNull()
        if (credentials == null) { BridgeRuntime.update(false, "Pair with ChatGPT first."); stopSelf(); return START_NOT_STICKY }
        try {
            val nm = requireNotNull(getSystemService(NotificationManager::class.java))
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Phone Agent test receiver", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, BridgeActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("Phone Agent • тестовий режим").setContentText("Очікує на тестовий ping (до 20 хвилин)")
                .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop).build()).build()
            startForeground(ID, notification)
            wakeLock = requireNotNull(getSystemService(PowerManager::class.java)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneAgent:BridgeTest")
            wakeLock?.setReferenceCounted(false)
            wakeLock?.acquire(TEST_WINDOW_MS)
        } catch (_: Exception) {
            BridgeRuntime.update(false, "Could not start foreground test receiver."); stopSelf(); return START_NOT_STICKY
        }
        cancelled.set(false)
        BridgeRuntime.update(true, "Connecting to private bridge…")
        val deadline = SystemClock.elapsedRealtime() + TEST_WINDOW_MS
        worker = Thread({
            var lastResult = ""
            var failures = 0
            var done = "20-minute diagnostic window ended."
            try {
                while (!cancelled.get() && SystemClock.elapsedRealtime() < deadline) {
                    try {
                        val locked = requireNotNull(getSystemService(KeyguardManager::class.java)).isDeviceLocked
                        val result = request(credentials, JSONObject().put("action", "poll").put("locked", locked))
                        failures = 0
                        val command = result.optJSONObject("command")
                        if (command != null && command.optString("type") == "ping") {
                            val commandId = command.getString("id")
                            if (!cancelled.get()) {
                                val ack = request(credentials, JSONObject().put("action", "ack").put("id", commandId).put("locked", locked))
                                if (ack.optBoolean("ok")) lastResult = "Last ping acknowledged (${if (locked) "locked" else "unlocked"})"
                            }
                        }
                        BridgeRuntime.update(true, "Online • ${if (locked) "locked" else "unlocked"}\n${lastResult.ifEmpty { "Waiting for a test ping." }}")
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
        cancelled.set(true); worker?.interrupt(); worker = null
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        BridgeRuntime.update(false, "Test receiver stopped.")
        super.onDestroy()
    }
}
