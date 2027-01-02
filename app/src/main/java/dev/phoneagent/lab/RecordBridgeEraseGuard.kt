package dev.phoneagent.lab

import android.content.Context
import dev.phoneagent.domain.personal.RecordBridgeErasePolicy

/**
 * A durable, payload-free cooldown after polling, including across process restart.
 * Both polling and explicit fixture erase share this lock in the app process.
 */
internal object RecordBridgeEraseGuard {
    private const val PREFS = "personal_record_bridge_guard_v1"
    private const val DEADLINE = "erase_not_before_ms"

    private fun persistBarrier(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val next = RecordBridgeErasePolicy.afterPoll(
            System.currentTimeMillis(), prefs.getLong(DEADLINE, 0L),
        )
        // Fail closed: never poll when a receipt-erasure barrier cannot be persisted.
        check(prefs.edit().putLong(DEADLINE, next).commit())
    }

    @Synchronized fun <T> withPoll(context: Context, action: () -> T): T {
        persistBarrier(context)
        return try {
            action()
        } finally {
            // A long in-flight result cannot race a local context erase.
            persistBarrier(context)
        }
    }

    @Synchronized fun mayErase(context: Context): Boolean = runCatching {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        RecordBridgeErasePolicy.mayErase(System.currentTimeMillis(), prefs.getLong(DEADLINE, 0L),
            RecordBridgeReceiver.active.value)
    }.getOrDefault(false)

    @Synchronized fun eraseIfSafe(context: Context, erase: () -> Unit): Boolean {
        if (!mayErase(context)) return false
        erase()
        return true
    }
}
