package dev.phoneagent.shellruntime

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/** Visible, user-triggered short-lived setup. Never arms the call receiver. */
class PairSetupService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var destroyed = false
    private var lastMessage: String? = null
    private val updateNotification = object : Runnable {
        override fun run() {
            if (destroyed) return
            val message = ShellRuntime.state.value.message
            if (message != lastMessage) {
                lastMessage = message
                runCatching {
                    PairReplyReceiver.manager(this@PairSetupService).notify(
                        PairReplyReceiver.ID, PairReplyReceiver.progress(this@PairSetupService, message))
                }
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (started) return START_NOT_STICKY
        started = true
        val code = intent?.getStringExtra(CODE).orEmpty()
        val port = intent?.getIntExtra(PORT, 0) ?: 0
        intent?.removeExtra(CODE)
        try {
            startForeground(PairReplyReceiver.ID, PairReplyReceiver.progress(this, "Шукаю локальний порт…"))
        } catch (_: Exception) {
            runCatching { PairReplyReceiver.show(this, "Не вдалося запустити сполучення. Відкрий Phone Agent і повтори.") }
            stopSelf()
            return START_NOT_STICKY
        }
        if (!LaunchProtocol.code(code) || (port != 0 && !LaunchProtocol.port(port))) {
            finishSetup(false)
            return START_NOT_STICKY
        }
        val done: (Boolean) -> Unit = { running -> handler.post { finishSetup(running) } }
        if (port == 0) ShellRuntime.pairAuto(this, code, done)
        else ShellRuntime.pair(this, port, code, done)
        handler.post(updateNotification)
        return START_NOT_STICKY
    }

    private fun finishSetup(running: Boolean) {
        if (destroyed) return
        handler.removeCallbacks(updateNotification)
        stopForeground(STOP_FOREGROUND_REMOVE)
        val state = ShellRuntime.state.value
        runCatching {
            val pairingFailed = state.message.startsWith("Не вдалося сполучити") ||
                state.message.startsWith("Не вдалося знайти порт сполучення")
            if (running || (state.paired && !pairingFailed)) PairReplyReceiver.showResult(this, state.message)
            else PairReplyReceiver.show(this, state.message)
        }
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        internal const val PORT = "pair_port"
        internal const val CODE = "pair_code"
    }
}
