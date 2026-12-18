package dev.phoneagent.lab

import android.app.*
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import dev.phoneagent.data.BridgeClient
import dev.phoneagent.data.UnpairedException
import dev.phoneagent.domain.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koin.android.ext.android.inject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class ReceiverState(val running: Boolean = false, val online: Boolean = false,
                         val armed: Boolean = false, val message: String = "Приймач вимкнений",
                         val lastResult: CallResult? = null)
internal object BridgeRuntime {
    private val mutable = MutableStateFlow(ReceiverState())
    val state = mutable.asStateFlow()
    @Synchronized fun update(running: Boolean, message: String, online: Boolean = false, armed: Boolean = false,
                             result: CallResult? = null) {
        mutable.value = ReceiverState(running, online, armed, message, result ?: mutable.value.lastResult)
    }
}

/** A foreground, user-started, one-call receiver. The independent shell watchdog owns the SIM call. */
class BridgeService : Service() {
    private val settings: SettingsRepository by inject()
    private val history: HistoryRepository by inject()
    private val journal: EventJournal by inject()
    private val telephony: TelephonyGateway by inject()
    private val bridge: BridgeClient by inject()
    private val runner: CallRunner by inject()
    private val cancelled = AtomicBoolean(false)
    @Volatile private var worker: Thread? = null
    @Volatile private var remote: PhoneCallPort? = null
    private var wakeLock: PowerManager.WakeLock? = null
    companion object {
        const val ACTION_STOP = "dev.phoneagent.lab.STOP_BRIDGE"
        const val ACTION_LOCAL_TEST = "dev.phoneagent.lab.LOCAL_TEST"
        const val TEST_NUMBER = "test_number"
        private const val CHANNEL = "phone_agent_test_bridge"
        private const val ID = 72
        private const val TEST_WINDOW_MS = 20 * 60 * 1000L
        private const val POLL_MS = 8_000L
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cancelled.set(true)
            BridgeRuntime.update(true, "Зупиняю…")
            Thread { runCatching { remote?.stop() } }.start()
            return START_NOT_STICKY
        }
        if (worker != null) return START_NOT_STICKY
        val local = intent?.action == ACTION_LOCAL_TEST
        val number = if (local) intent?.getStringExtra(TEST_NUMBER) else null
        val credentials = runCatching { settings.credentials() }.getOrNull()
        val key = runCatching { settings.apiKey() }.getOrNull()
        val client = telephony.connect()
        if ((!local && credentials == null) || key == null || client == null ||
            (local && (number == null || !CallPolicy.allowed(number)))) {
            BridgeRuntime.update(false, "Заверши налаштування підключення.")
            stopSelf(); return START_NOT_STICKY
        }
        val model = settings.model()
        val profile = settings.profile()
        cancelled.set(false)
        remote = client
        try {
            val nm = requireNotNull(getSystemService(NotificationManager::class.java))
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Phone Agent", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, BridgeActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle(if (local) "Phone Agent · тестовий дзвінок" else "Phone Agent · приймач")
                .setContentText(if (local) "Торкнися «Зупинити», щоб скасувати" else "Один дзвінок · очікування до 20 хв")
                .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel, "Зупинити", stop).build()).build()
            startForeground(ID, notification)
            wakeLock = requireNotNull(getSystemService(PowerManager::class.java)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneAgent:BridgeTest")
            wakeLock?.setReferenceCounted(false)
            wakeLock?.acquire((if (local) 0L else TEST_WINDOW_MS) + profile.maxSeconds * 1000L + 60_000L)
        } catch (e: Exception) {
            journal.failure("receiver", "foreground", e)
            BridgeRuntime.update(false, "Не вдалося запустити приймач.")
            stopSelf(); return START_NOT_STICKY
        }
        BridgeRuntime.update(true, if (local) "Підготовка тестового дзвінка…" else "Підключення…")
        journal.event("receiver", if (local) "local_test_start" else "start")
        worker = Thread({
            var done = "Час очікування вичерпано."
            try {
                if (local) {
                    val result = execute(client, number!!, "[DIRECT] Це погоджений тест телефонного зв'язку. Запитай співрозмовника, чи добре чути голос. Після відповіді подякуй та попрощайся.",
                        key, model, profile.copy(opening = "Привіт! Це тестовий дзвінок AI-помічника.", askConsent = true), profile.maxSeconds,
                        null, null, true)
                    BridgeRuntime.update(true, "Тест завершено", result = result)
                    done = "Тест завершено."
                } else done = receive(credentials!!, client, key, model, profile)
            } catch (e: Exception) {
                journal.failure("receiver", "worker", e)
                done = "Приймач завершився з помилкою: ${e.javaClass.simpleName}"
            } finally {
                if (cancelled.get()) done = "Приймач зупинено."
                BridgeRuntime.update(false, done)
                journal.event("receiver", "stop")
                stopSelf(startId)
            }
        }, "phone-agent-receiver").apply { start() }
        return START_NOT_STICKY
    }

    private fun receive(credentials: DeviceCredentials, client: PhoneCallPort, key: String,
                        model: String, profile: AssistantProfile): String {
        val deadline = SystemClock.elapsedRealtime() + TEST_WINDOW_MS
        var armed = true
        var failures = 0
        var lastReadiness = ""
        while (!cancelled.get() && SystemClock.elapsedRealtime() < deadline) {
            try {
                val locked = requireNotNull(getSystemService(KeyguardManager::class.java)).isDeviceLocked
                val readiness = if (armed && client.isAlive() && deadline - SystemClock.elapsedRealtime() >= 15_000L)
                    runCatching { client.preflight() }.getOrDefault("shell_unavailable") else "not_armed"
                if (lastReadiness != readiness) {
                    journal.event("telephony", readiness)
                    lastReadiness = readiness
                }
                val ready = readiness == "ready"
                val command = bridge.poll(credentials, locked, ready).optJSONObject("command")
                failures = 0
                if (command != null && !cancelled.get()) {
                    val id = command.getString("id")
                    when (command.optString("type")) {
                        "ping" -> if (bridge.ack(credentials, id, locked)) journal.event("bridge", "ping_ack")
                        "call" -> if (ready) {
                            val number = command.optString("number")
                            val task = command.optString("task").trim()
                            if (CallPolicy.allowed(number) && task.isNotEmpty() && task.length <= 1200 &&
                                command.optLong("expires_at", 0) > System.currentTimeMillis()) {
                                armed = false // Never re-arm/retry a claim after a lost response.
                                val claim = bridge.claim(credentials, id, profile.maxSeconds)
                                if (claim.optBoolean("ok")) {
                                    val seconds = minOf(claim.optInt("max_seconds", CallPolicy.DEFAULT_SECONDS), profile.maxSeconds)
                                    val result = execute(client, number, task, key, model, profile, seconds, credentials, id, false)
                                    BridgeRuntime.update(true, "Дзвінок завершено", result = result)
                                    var sent = false
                                    for (attempt in 0..1) {
                                        sent = runCatching { bridge.finish(credentials, id, result) }.getOrDefault(false)
                                        if (sent) break
                                        if (attempt == 0) runCatching { Thread.sleep(200) }
                                    }
                                    journal.event("bridge", if (sent) "result_uploaded" else "result_upload_failed")
                                    return if (sent) "Дзвінок завершено." else "Дзвінок завершено; результат не доставлено до ChatGPT."
                                }
                                return "Команду не підтверджено. Запусти приймач повторно."
                            }
                        }
                    }
                }
                BridgeRuntime.update(true, if (ready) "Очікую команду від ChatGPT" else "Не готовий: $readiness",
                    online = true, armed = ready)
            } catch (_: UnpairedException) { return "Підключення відкликано. Сполучи пристрій повторно." }
            catch (e: Exception) {
                journal.failure("bridge", "poll_or_claim", e)
                if (!armed) return "Команда не підтверджена; повторний набір заблоковано."
                failures++
                BridgeRuntime.update(true, "Немає зв’язку. Повторна спроба $failures…")
            }
            // Short sleeps allow prompt stop without interrupting native audio or result upload.
            repeat((POLL_MS / 200).toInt()) { if (cancelled.get()) return "Приймач зупинено."; Thread.sleep(200) }
        }
        return "Час очікування вичерпано."
    }

    private fun execute(client: PhoneCallPort, number: String, task: String, key: String, model: String,
                        profile: AssistantProfile, seconds: Int, credentials: DeviceCredentials?, id: String?,
                        local: Boolean): CallResult {
        val started = SystemClock.elapsedRealtime()
        val progress = AtomicReference("preparing")
        val reporter = Executors.newSingleThreadScheduledExecutor()
        if (credentials != null && id != null) reporter.scheduleWithFixedDelay({
            runCatching {
                if (bridge.progress(credentials, id, progress.get()).optBoolean("cancel_requested")) {
                    cancelled.set(true); client.stop()
                }
            }.onFailure { journal.failure("bridge", "progress", it) }
        }, 0, 2, TimeUnit.SECONDS)
        val result = try {
            runner.execute(client, number, task, key, model, profile, seconds, cancelled) { code ->
                progress.set(code)
                BridgeRuntime.update(true, "Дзвінок: $code")
            }
        } finally { reporter.shutdownNow() }
        journal.metric("call_duration_ms", SystemClock.elapsedRealtime() - started)
        runCatching { history.append(CallHistoryEntry(System.currentTimeMillis(),
            (SystemClock.elapsedRealtime() - started) / 1000L, model, result.status, result.summary, local)) }
            .onFailure { journal.failure("history", "save", it) }
        return result
    }

    override fun onDestroy() {
        cancelled.set(true)
        val client = remote
        val runningWorker = worker
        Thread({
            if (runningWorker?.isAlive == true) runCatching { client?.stop() }
            runCatching { runningWorker?.join(8000) }
            wakeLock?.let { if (it.isHeld) it.release() }
        }, "phone-agent-stop").start()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (BridgeRuntime.state.value.running) BridgeRuntime.update(false, "Приймач зупинено. Перевір телефон, якщо був активний дзвінок.")
        super.onDestroy()
    }
}
