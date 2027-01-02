package dev.phoneagent.lab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import dev.phoneagent.data.BridgeClient
import dev.phoneagent.data.HttpStatusException
import dev.phoneagent.data.UnpairedException
import dev.phoneagent.data.personal.AndroidPersonalStores
import dev.phoneagent.data.personal.DiagnosticFixtureCodec
import dev.phoneagent.data.personal.DiagnosticRecordBridge
import dev.phoneagent.data.personal.DiagnosticRecordBridgePoller
import dev.phoneagent.data.personal.RecordBridgePollOutcome
import dev.phoneagent.data.personal.diagnosticFixtureContext
import dev.phoneagent.domain.SettingsRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.android.ext.android.inject

/** Separate locally enabled, time-bounded receiver; never starts home or call receivers. */
internal class RecordBridgeReceiver : Service() {
    private val settings: SettingsRepository by inject()
    private val bridge: BridgeClient by inject()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var job: Job? = null

    companion object {
        const val START = "dev.phoneagent.lab.START_RECORD_BRIDGE"
        const val STOP = "dev.phoneagent.lab.STOP_RECORD_BRIDGE"
        private const val CHANNEL = "personal_record_bridge"
        private const val NOTIFICATION = 82
        private const val WINDOW_MS = 20 * 60 * 1000L
        val active = MutableStateFlow(false)
        val status = MutableStateFlow("Тестовий Bridge вимкнено")
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            active.value = false
            status.value = "Тестовий Bridge зупинено"
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != START) {
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        if (job != null) return START_NOT_STICKY
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Тестовий Bridge", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 82, Intent(this, BridgeActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(this, 83, Intent(this, RecordBridgeReceiver::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE)
            startForeground(NOTIFICATION, Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("Personal Agent · тестовий Bridge")
                .setContentText("Лише тестові записи · до 20 хв")
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,
                    "Зупинити", stop).build())
                .setOngoing(true).build())
        } catch (_: Exception) {
            status.value = "Android не дозволив запустити тестовий Bridge"
            stopSelf()
            return START_NOT_STICKY
        }

        val credentials = runCatching { settings.credentials() }.getOrNull()
        if (credentials == null) {
            status.value = "Спочатку сполучи ChatGPT Bridge"
            stopSelf()
            return START_NOT_STICKY
        }
        active.value = true
        status.value = "Підключення тестового Bridge…"
        job = scope.launch {
            val deadline = SystemClock.elapsedRealtime() + WINDOW_MS
            val wire = DiagnosticRecordBridge(openRepository = {
                AndroidPersonalStores.open(applicationContext, diagnosticFixtureContext, DiagnosticFixtureCodec)
            })
            val poller = DiagnosticRecordBridgePoller(wire, bridge::request)
            fun authorized(): Boolean = active.value && isActive &&
                SystemClock.elapsedRealtime() < deadline &&
                runCatching { settings.credentials() == credentials }.getOrDefault(false)
            try {
                while (authorized()) {
                    try {
                        val outcome = RecordBridgeEraseGuard.withPoll(applicationContext) {
                            poller.pollOnce(credentials, ::authorized)
                        }
                        when (outcome) {
                            RecordBridgePollOutcome.IDLE -> status.value = "Очікую тестову команду"
                            RecordBridgePollOutcome.ACKNOWLEDGED -> status.value = "Результат тестової команди підтверджено"
                            RecordBridgePollOutcome.UNCONFIRMED -> status.value = "Підтвердження не отримано; очікую повтор"
                            RecordBridgePollOutcome.UNAVAILABLE -> {
                                status.value = "Тестові команди недоступні у ChatGPT Bridge"
                                break
                            }
                            RecordBridgePollOutcome.STOPPED -> break
                        }
                    } catch (_: UnpairedException) {
                        status.value = "Сполучення або доступ до Bridge не підтверджено"
                        break
                    } catch (e: HttpStatusException) {
                        if (e.status in listOf(400, 404, 405, 422)) {
                            status.value = "Тестові команди не підтримуються провайдером"
                            break
                        }
                        status.value = "Немає зв’язку; очікую повтор"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        status.value = "Немає підтвердження; очікую повтор"
                    }
                    delay(12_000)
                }
            } finally {
                if (SystemClock.elapsedRealtime() >= deadline) status.value = "Час тестового Bridge вичерпано"
                else if (active.value && runCatching { settings.credentials() != credentials }.getOrDefault(true))
                    status.value = "Сполучення змінено"
                active.value = false
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        active.value = false
        status.value = "Android завершив час роботи тестового Bridge"
        stopSelf()
    }

    override fun onDestroy() {
        active.value = false
        scope.cancel()
        if (status.value.startsWith("Очікую") || status.value.startsWith("Підключення"))
            status.value = "Тестовий Bridge зупинено"
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
