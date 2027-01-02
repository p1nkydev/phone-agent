package dev.phoneagent.lab

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import dev.phoneagent.data.personal.AndroidPersonalStores
import dev.phoneagent.data.personal.schedule.ScheduleCodec
import dev.phoneagent.domain.personal.ContextKey
import dev.phoneagent.domain.personal.RecordId
import dev.phoneagent.domain.personal.StoredRecord
import dev.phoneagent.domain.personal.schedule.*
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Android wake-up adapter only. The durable scheduler owns state/claims; WorkManager never
 * treats a stale wake-up or a successful worker return as proof that a reminder was received.
 */
object PersonalScheduler {
    private val contextKey = ContextKey("scheduler")
    private val diagnosticContextKey = ContextKey("scheduler_diagnostic")
    private const val RECOVERY = "personal-schedule-recovery-v1"
    private const val RECOVER_NOW = "personal-schedule-recover-now-v1"
    private const val CHANNEL = "personal-schedule-reminders-v1"
    private const val NOTIFICATION_ID = 0
    private const val INPUT_ID = "schedule_id"
    private const val INPUT_GENERATION = "generation"
    private const val INPUT_ORDINAL = "ordinal"
    private const val INPUT_WAKE = "wake"
    private const val INPUT_DIAGNOSTIC = "diagnostic"

    private val handlers = ConcurrentHashMap<ScheduleActionKind, ScheduleActionHandler>()

    /** Called by a trusted domain composition root, never by a stored task or the bridge payload. */
    fun register(kind: ScheduleActionKind, handler: ScheduleActionHandler) {
        require(kind != ScheduleActionKind.REMINDER) { "Reminder handler is built in" }
        val previous = handlers.putIfAbsent(kind, handler)
        require(previous == null || previous === handler) { "Action already registered" }
    }

    /** IO dispatcher; each instance reads the same authenticated persisted store. */
    fun coordinator(context: Context, clock: Clock = Clock.systemUTC(), diagnostic: Boolean = false): ScheduleCoordinator {
        val app = context.applicationContext
        val reminder = NotificationHandler(app, diagnostic)
        val registry = ScheduleActionRegistry { kind ->
            if (kind == ScheduleActionKind.REMINDER) reminder else if (diagnostic) null else handlers[kind]
        }
        return ScheduleCoordinator(AndroidPersonalStores.open(app, if (diagnostic) diagnosticContextKey else contextKey, ScheduleCodec, clock), registry, clock)
    }

    /** App launch/reboot. No new tasks, notifications, or device actions are created here. */
    fun ensureRecovery(context: Context) {
        // Enqueue rather than blocking application startup on an OS service.
        runCatching {
            val manager = WorkManager.getInstance(context.applicationContext)
            manager.enqueueUniquePeriodicWork(RECOVERY, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PersonalScheduleRecoveryWorker>(15, TimeUnit.MINUTES).build())
            manager.enqueueUniqueWork(RECOVER_NOW, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<PersonalScheduleRecoveryWorker>().build())
        }
    }

    /** IO dispatcher; false is an enqueue error, not a status that the reminder was delivered. */
    fun enqueueFor(context: Context, record: StoredRecord<ScheduledTask>, clock: Clock = Clock.systemUTC(),
                   diagnostic: Boolean = false): Boolean {
        val task = record.draft.value
        val key = task.key(record.id) ?: return true
        val wake = task.nextWakeAt() ?: return true
        return try {
            val delay = Duration.between(clock.instant(), wake).toMillis().coerceAtLeast(0)
            val request = OneTimeWorkRequestBuilder<PersonalScheduleWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
                .setInputData(Data.Builder().putString(INPUT_ID, record.id.value)
                    .putLong(INPUT_GENERATION, key.generation).putLong(INPUT_ORDINAL, key.ordinal)
                    .putLong(INPUT_WAKE, wake.toEpochMilli()).putBoolean(INPUT_DIAGNOSTIC, diagnostic).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("personal-schedule-${if (diagnostic) "test-" else ""}${key.opaqueId}-${wake.toEpochMilli()}",
                    ExistingWorkPolicy.KEEP, request).result.get(10, TimeUnit.SECONDS)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun cancelNotification(context: Context, key: OccurrenceKey, diagnostic: Boolean = false) {
        context.getSystemService(NotificationManager::class.java).cancel(tag(key, diagnostic), NOTIFICATION_ID)
    }

    fun notificationAvailable(context: Context): Boolean =
        NotificationHandler(context.applicationContext, false).notificationsAllowed()

    internal fun diagnostic(input: Data): Boolean = input.getBoolean(INPUT_DIAGNOSTIC, false)

    private fun tag(key: OccurrenceKey, diagnostic: Boolean) = if (diagnostic) "test-" + key.opaqueId else key.opaqueId

    internal fun key(input: Data): OccurrenceKey = OccurrenceKey(
        RecordId(requireNotNull(input.getString(INPUT_ID))),
        input.getLong(INPUT_GENERATION, -1), input.getLong(INPUT_ORDINAL, -1),
    )

    internal fun sameWake(input: Data, row: StoredRecord<ScheduledTask>, key: OccurrenceKey): Boolean =
        row.draft.value.key(row.id) == key &&
            row.draft.value.nextWakeAt()?.toEpochMilli() == input.getLong(INPUT_WAKE, Long.MIN_VALUE)

    private class NotificationHandler(private val context: Context, private val diagnostic: Boolean) : ScheduleActionHandler {
        private val manager = context.getSystemService(NotificationManager::class.java)
        // A stable Android tag prevents two simultaneously visible cards, but cannot prove that
        // a dismissed notification won't alert again after a crash. Never replay an ambiguous post.
        override val replaySafe = false

        fun notificationsAllowed(): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED && manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

        override fun availability(occurrence: ScheduledOccurrence): ActionAvailability =
            if (notificationsAllowed()) ActionAvailability.READY else ActionAvailability.PERMISSION_DENIED

        override fun obsolete(occurrence: ScheduledOccurrence, result: ActionResult) {
            if (result == ActionResult.POSTED || result == ActionResult.UNCERTAIN)
                manager.cancel(tag(occurrence.key, diagnostic), NOTIFICATION_ID)
        }

        override fun dispatch(occurrence: ScheduledOccurrence): ActionResult {
            if (!notificationsAllowed()) return ActionResult.PERMISSION_DENIED
            return try {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "Нагадування Personal Agent",
                    NotificationManager.IMPORTANCE_DEFAULT))
                if (!notificationsAllowed()) return ActionResult.PERMISSION_DENIED
                val intent = PendingIntent.getActivity(context, 0,
                    Intent(context, BridgeActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val public = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("Personal Agent").setContentText("Нагадування").build()
                val notification = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("Personal Agent").setContentText(occurrence.label)
                    .setContentIntent(intent).setAutoCancel(true).setOnlyAlertOnce(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(public).build()
                manager.notify(tag(occurrence.key, diagnostic), NOTIFICATION_ID, notification)
                ActionResult.POSTED // submitted to Android, not proof the user saw or heard it.
            } catch (_: SecurityException) {
                ActionResult.PERMISSION_DENIED
            } catch (_: Exception) {
                ActionResult.UNCERTAIN
            }
        }
    }
}

class PersonalScheduleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val key = PersonalScheduler.key(inputData)
            val diagnostic = PersonalScheduler.diagnostic(inputData)
            val coordinator = PersonalScheduler.coordinator(applicationContext, diagnostic = diagnostic)
            coordinator.dispatch(key)
            val current = coordinator.get(key.taskId) ?: return@withContext Result.success()
            // If state/wake is unchanged (early wake, competing claim or storage capacity),
            // WorkManager KEEP would discard a duplicate enqueue while this worker is running.
            if (PersonalScheduler.sameWake(inputData, current, key)) return@withContext retryOrFail()
            if (PersonalScheduler.enqueueFor(applicationContext, current, diagnostic = diagnostic)) Result.success() else retryOrFail()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            retryOrFail()
        }
    }

    private fun retryOrFail(): Result = if (runAttemptCount >= 8) Result.failure() else Result.retry()
}

class PersonalScheduleRecoveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            var success = true
            for (diagnostic in listOf(false, true)) {
                val coordinator = PersonalScheduler.coordinator(applicationContext, diagnostic = diagnostic)
                var after: RecordId? = null
                do {
                    val page = coordinator.page(after, 200)
                    for (row in page.records) {
                        if (!PersonalScheduler.enqueueFor(applicationContext, row, diagnostic = diagnostic)) success = false
                    }
                    after = page.nextAfter
                } while (after != null)
            }
            if (success) Result.success() else Result.retry()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

/** WorkManager persists work; recovery also reconciles any crash between state commit and enqueue. */
class PersonalScheduleBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) PersonalScheduler.ensureRecovery(context)
    }
}
