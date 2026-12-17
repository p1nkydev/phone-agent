package dev.phoneagent.shellruntime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Android's pairing dialog must remain open. The notification lets the owner
 * submit its six-digit code without leaving Settings. Port + code remains an
 * explicit fallback when Android does not advertise its own pairing port.
 */
class PairReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val input = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(INPUT)?.toString().orEmpty()
        val pair = LaunchProtocol.parsePairReply(input)
        if (pair == null) {
            runCatching { show(context, "Введи 6 цифр коду. Ручний варіант: порт, пробіл, 6 цифр.") }
            return
        }
        // Discovery + TLS pairing + Binder startup can outlive a receiver's
        // goAsync deadline. A user-triggered, short-lived service owns the work.
        runCatching {
            context.startForegroundService(Intent(context, PairSetupService::class.java)
                .putExtra(PairSetupService.PORT, pair.port ?: 0)
                .putExtra(PairSetupService.CODE, pair.code))
        }.onFailure {
            runCatching { show(context, "Не вдалося почати сполучення. Відкрий Phone Agent і повтори.") }
        }
    }

    companion object {
        private const val ACTION = "dev.phoneagent.lab.PAIR_LOCAL_ADB"
        private const val INPUT = "port_and_code"
        private const val CHANNEL = "local_adb_pairing"
        internal const val ID = 76

        internal fun manager(context: Context) = requireNotNull(context.getSystemService(NotificationManager::class.java))

        private fun builder(context: Context, body: String): Notification.Builder {
            manager(context).createNotificationChannel(
                NotificationChannel(CHANNEL, "Локальне сполучення ADB", NotificationManager.IMPORTANCE_HIGH))
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("Сполучення Phone Agent з Android")
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_SECRET)
        }

        fun show(context: Context, body: String =
            "У Wireless debugging відкрий сполучення за кодом. У цьому сповіщенні введи лише 6 цифр. Порт знайдемо автоматично.") {
            val nm = manager(context)
            check(nm.areNotificationsEnabled()) { "Notifications disabled" }
            val reply = PendingIntent.getBroadcast(context, ID,
                Intent(context, PairReplyReceiver::class.java).setAction(ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            val input = RemoteInput.Builder(INPUT).setLabel("6 цифр або порт і код").build()
            val action = Notification.Action.Builder(android.R.drawable.ic_menu_edit, "Ввести код", reply)
                .addRemoteInput(input).setAllowGeneratedReplies(false)
                .setAuthenticationRequired(true).build()
            nm.notify(ID, builder(context, body).addAction(action).setAutoCancel(true).build())
        }

        internal fun progress(context: Context, body: String) =
            builder(context, body).setOngoing(true).build()

        internal fun showResult(context: Context, body: String) {
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, ID, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            manager(context).notify(ID, builder(context, body)
                .setContentIntent(open).setAutoCancel(true).build())
        }
    }
}
