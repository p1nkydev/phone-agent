package dev.phoneagent.lab

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import dev.phoneagent.domain.personal.RecordBridgeEraseBarrier
import dev.phoneagent.domain.personal.RecordBridgeErasePolicy

/**
 * A durable, payload-free cooldown after polling. Monotonic within a boot;
 * after a reboot/unavailable boot identity, wait a fresh full cooldown.
 * Both polling and explicit fixture erase share this lock in the app process.
 */
internal object RecordBridgeEraseGuard {
    private const val PREFS = "personal_record_bridge_guard_v1"
    private const val DEADLINE = "erase_not_before_elapsed_ms"
    private const val SINCE = "erase_since_elapsed_ms"
    private const val BOOT = "erase_boot_count"
    private var unknownBootEstablishedInProcess = false

    private fun bootIdentity(context: Context): Int? =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }
            .getOrNull()?.takeIf { it >= 0 }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readBarrier(prefs: SharedPreferences): RecordBridgeEraseBarrier? {
        if (!prefs.contains(DEADLINE)) {
            require(!prefs.contains(SINCE) && !prefs.contains(BOOT))
            return null
        }
        return RecordBridgeEraseBarrier(
            prefs.getInt(BOOT, -1).takeIf { it >= 0 },
            prefs.getLong(SINCE, -1L), prefs.getLong(DEADLINE, -1L),
        )
    }

    private fun writeBarrier(prefs: SharedPreferences, barrier: RecordBridgeEraseBarrier) {
        // Fail closed: never poll or erase if the receipt-erasure barrier cannot be persisted.
        check(prefs.edit().putLong(SINCE, barrier.sinceElapsedMs)
            .putLong(DEADLINE, barrier.notBeforeElapsedMs)
            .putInt(BOOT, barrier.bootIdentity ?: -1).commit())
        unknownBootEstablishedInProcess = barrier.bootIdentity == null
    }

    private fun persistBarrier(context: Context) =
        writeBarrier(prefs(context), RecordBridgeErasePolicy.afterPoll(
            SystemClock.elapsedRealtime(), bootIdentity(context),
        ))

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
        val preferences = prefs(context)
        val previous = readBarrier(preferences)
        val now = SystemClock.elapsedRealtime()
        val currentBoot = bootIdentity(context)
        val barrier = RecordBridgeErasePolicy.reconcile(
            previous, now, currentBoot, unknownBootEstablishedInProcess,
        )
        if (barrier != null && barrier != previous) writeBarrier(preferences, barrier)
        RecordBridgeErasePolicy.mayErase(now, barrier, RecordBridgeReceiver.active.value)
    }.getOrDefault(false)

    @Synchronized fun eraseIfSafe(context: Context, erase: () -> Unit): Boolean {
        if (!mayErase(context)) return false
        erase()
        return true
    }
}
