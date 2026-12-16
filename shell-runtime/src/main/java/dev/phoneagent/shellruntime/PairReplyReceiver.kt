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
 * Android's pairing dialog must remain open. Notification RemoteInput allows
 * entering the displayed local port and code without leaving Settings.
 */
class PairReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val input = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(INPUT)?.toString().orEmpty()
        val pair = LaunchProtocol.parsePairReply(input)
        val result = goAsync()
        if (pair == null) {
            show(context, "Некоректний формат. Введи порт, пробіл і 6 цифр коду.")
            result.finish()
            return
        }
        ShellRuntime.pair(context, pair.first, pair.second) {
            val nm = context.getSystemService(NotificationManager::class.java)
            runCatching {
                nm?.notify(ID, Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                    .setContentTitle("Phone Agent · локальний ADB")
                    .setContentText(ShellRuntime.state.value.message)
                    .setAutoCancel(true)
                    .build())
            }
            result.finish()
        }
    }

    companion object {
        private const val ACTION = "dev.phoneagent.lab.PAIR_LOCAL_ADB"
        private const val INPUT = "port_and_code"
        private const val CHANNEL = "local_adb_pairing"
        private const val ID = 76

        fun show(context: Context, body: String = "У Wireless debugging відкрий сполучення за кодом. Введи порт та 6 цифр через пробіл.") {
            val nm = requireNotNull(context.getSystemService(NotificationManager::class.java))
            check(nm.areNotificationsEnabled()) { "Notifications disabled" }
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Локальне сполучення ADB", NotificationManager.IMPORTANCE_HIGH))
            val reply = PendingIntent.getBroadcast(context, ID,
                Intent(context, PairReplyReceiver::class.java).setAction(ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            val input = RemoteInput.Builder(INPUT).setLabel("Порт і код, наприклад 34567 012345").build()
            val action = Notification.Action.Builder(android.R.drawable.ic_menu_edit, "Ввести порт і код", reply)
                .addRemoteInput(input).setAllowGeneratedReplies(false).build()
            nm.notify(ID, Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("Сполучення Phone Agent з Android")
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .addAction(action).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .build())
        }
    }
}
