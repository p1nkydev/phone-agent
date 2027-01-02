package dev.phoneagent.domain.personal.schedule

import dev.phoneagent.domain.personal.RecordId
import dev.phoneagent.domain.personal.RecordReference
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

enum class RecurrenceUnit { ONCE, DAYS, WEEKS, MONTHS }

data class Recurrence(val unit: RecurrenceUnit, val interval: Int = 1) {
    init { require(interval in 1..366 && (unit != RecurrenceUnit.ONCE || interval == 1)) }
}

enum class OverlapPolicy { EARLIER, LATER }
enum class MissedPolicy { FIRE_ONCE, SKIP_AFTER_GRACE }

/** Schedule in the owner's civil time (Kyiv by default). Gaps shift forward by the DST gap. */
data class ScheduleSpec(
    val anchor: LocalDateTime,
    val zone: ZoneId = ZoneId.of("Europe/Kyiv"),
    val recurrence: Recurrence = Recurrence(RecurrenceUnit.ONCE),
    val overlap: OverlapPolicy = OverlapPolicy.EARLIER,
    val missed: MissedPolicy = MissedPolicy.FIRE_ONCE,
    val graceMinutes: Int = 15,
) {
    init {
        require(anchor.year in 1900..9999)
        require(graceMinutes in 0..10080)
    }

    /** Anchored calendar arithmetic: e.g. Jan 31 monthly -> Feb end -> Mar 31. */
    fun dueAt(ordinal: Long): Instant? {
        if (ordinal !in 0..MAX_ORDINAL) return null
        if (recurrence.unit == RecurrenceUnit.ONCE && ordinal != 0L) return null
        return try {
            val units = Math.multiplyExact(ordinal, recurrence.interval.toLong())
            val local = when (recurrence.unit) {
                RecurrenceUnit.ONCE -> anchor
                RecurrenceUnit.DAYS -> anchor.plusDays(units)
                RecurrenceUnit.WEEKS -> anchor.plusWeeks(units)
                RecurrenceUnit.MONTHS -> anchor.plusMonths(units)
            }
            if (local.year > 9999) return null
            val resolved = local.atZone(zone)
            (if (overlap == OverlapPolicy.LATER) resolved.withLaterOffsetAtOverlap()
                else resolved.withEarlierOffsetAtOverlap()).toInstant()
        } catch (_: DateTimeException) {
            null
        } catch (_: ArithmeticException) {
            null
        }
    }

    /** Binary search avoids replaying years of missed occurrences. */
    fun firstAtOrAfter(instant: Instant, minimumOrdinal: Long = 0): Long? {
        if (minimumOrdinal !in 0..MAX_ORDINAL) return null
        var low = minimumOrdinal
        var high = if (recurrence.unit == RecurrenceUnit.ONCE) 0 else MAX_ORDINAL
        if (low > high) return null
        while (low < high) {
            val middle = low + (high - low) / 2
            val due = dueAt(middle)
            if (due == null || !due.isBefore(instant)) high = middle else low = middle + 1
        }
        return low.takeIf { dueAt(it)?.let { due -> !due.isBefore(instant) } == true }
    }

    companion object { const val MAX_ORDINAL = 100_000L }
}

/** Explicit action vocabulary. No string commands, URLs, intents or arbitrary callbacks in stored tasks. */
enum class ScheduleActionKind {
    REMINDER, CALENDAR_REMINDER, MAINTENANCE_REMINDER, VACUUM,
    PRESENCE, WORKOUT_REMINDER, GOAL_REMINDER, VENTILATION_REMINDER,
}

data class ScheduleAction(val kind: ScheduleActionKind, val subject: RecordReference? = null) {
    init { require(kind == ScheduleActionKind.REMINDER || subject != null) { "Domain subject is required" } }
}

data class OccurrenceKey(val taskId: RecordId, val generation: Long, val ordinal: Long) {
    init { require(generation > 0 && ordinal in 0..ScheduleSpec.MAX_ORDINAL) }

    /** Deterministic, opaque, safe for WorkManager and notification tag; same on retry/restart. */
    val opaqueId: String get() {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("personal-occurrence/1:".toByteArray())
        digest.update(taskId.value.toByteArray())
        digest.update(ByteBuffer.allocate(16).putLong(generation).putLong(ordinal).array())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

enum class ScheduleLifecycle { ACTIVE, DISABLED, WAITING_COMPLETION, COMPLETED, CANCELLED, EXPIRED }
enum class OccurrenceState {
    PENDING, CLAIMED, BLOCKED_PERMISSION, BLOCKED_OFFLINE, BLOCKED_DISABLED, FAILED, UNCERTAIN,
}
enum class OccurrenceOutcome { POSTED, APPLIED, MISSED, COMPLETED, CANCELLED }

data class Occurrence(
    val ordinal: Long,
    val state: OccurrenceState = OccurrenceState.PENDING,
    val attempts: Int = 0,
    val retryAt: Instant? = null,
    val leaseToken: String? = null,
    val leaseUntil: Instant? = null,
    val mayHaveDispatched: Boolean = false,
) {
    init {
        require(ordinal in 0..ScheduleSpec.MAX_ORDINAL && attempts in 0..8)
        require((leaseToken != null) == (leaseUntil != null))
        require((state == OccurrenceState.CLAIMED) == (leaseToken != null))
        require(leaseToken == null || leaseToken.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        require(state != OccurrenceState.CLAIMED || (retryAt == null && mayHaveDispatched))
        require(state != OccurrenceState.PENDING || (retryAt == null && attempts == 0 && !mayHaveDispatched))
        require(state != OccurrenceState.CLAIMED || attempts > 0)
    }
    override fun toString() = "Occurrence(state=$state)"
}

data class OccurrenceReport(
    val generation: Long,
    val ordinal: Long,
    val dueAt: Instant,
    val recordedAt: Instant,
    val outcome: OccurrenceOutcome,
) {
    init { require(generation > 0 && ordinal in 0..ScheduleSpec.MAX_ORDINAL) }
}

data class ScheduledTask(
    val label: String,
    val spec: ScheduleSpec,
    val action: ScheduleAction,
    val generation: Long = 1,
    val lifecycle: ScheduleLifecycle = ScheduleLifecycle.ACTIVE,
    val current: Occurrence? = Occurrence(0),
    val history: List<OccurrenceReport> = emptyList(),
) {
    init {
        require(label.isNotBlank() && label.length <= 120)
        require(generation > 0)
        require((lifecycle in setOf(ScheduleLifecycle.ACTIVE, ScheduleLifecycle.DISABLED)) == (current != null))
        require(current == null || spec.dueAt(current.ordinal) != null)
        require(history.size <= 64 && history.all { it.generation <= generation })
        require(history.distinctBy { it.generation to it.ordinal }.size == history.size)
        require(lifecycle != ScheduleLifecycle.WAITING_COMPLETION || history.lastOrNull()?.let {
            it.generation == generation && it.outcome == OccurrenceOutcome.POSTED
        } == true)
        require(current == null || history.none { it.generation == generation && it.ordinal == current.ordinal })
    }
    override fun toString() = "ScheduledTask(lifecycle=$lifecycle)"

    fun key(id: RecordId): OccurrenceKey? = current?.let { OccurrenceKey(id, generation, it.ordinal) }

    fun nextWakeAt(): Instant? {
        if (lifecycle != ScheduleLifecycle.ACTIVE) return null
        val occurrence = current ?: return null
        return when (occurrence.state) {
            OccurrenceState.PENDING -> spec.dueAt(occurrence.ordinal)
            OccurrenceState.CLAIMED -> occurrence.leaseUntil
            else -> occurrence.retryAt
        }
    }

    fun timing(now: Instant): TaskTiming {
        return when (lifecycle) {
            ScheduleLifecycle.DISABLED -> TaskTiming.DISABLED
            ScheduleLifecycle.WAITING_COMPLETION -> TaskTiming.WAITING_COMPLETION
            ScheduleLifecycle.COMPLETED -> TaskTiming.COMPLETED
            ScheduleLifecycle.CANCELLED -> TaskTiming.CANCELLED
            ScheduleLifecycle.EXPIRED -> TaskTiming.EXPIRED
            ScheduleLifecycle.ACTIVE -> {
                val occurrence = requireNotNull(current)
                when (occurrence.state) {
                    OccurrenceState.CLAIMED -> TaskTiming.RUNNING
                    OccurrenceState.BLOCKED_PERMISSION -> TaskTiming.PERMISSION_DENIED
                    OccurrenceState.BLOCKED_OFFLINE -> TaskTiming.OFFLINE
                    OccurrenceState.BLOCKED_DISABLED -> TaskTiming.DISABLED
                    OccurrenceState.FAILED -> TaskTiming.FAILED
                    OccurrenceState.UNCERTAIN -> TaskTiming.UNCERTAIN
                    OccurrenceState.PENDING -> {
                        val due = requireNotNull(spec.dueAt(occurrence.ordinal))
                        when {
                            now.isBefore(due) -> TaskTiming.UPCOMING
                            now.isAfter(due.plusSeconds(spec.graceMinutes * 60L)) -> TaskTiming.OVERDUE
                            else -> TaskTiming.DUE
                        }
                    }
                }
            }
        }
    }
}

enum class TaskTiming {
    UPCOMING, DUE, OVERDUE, RUNNING, PERMISSION_DENIED, OFFLINE, DISABLED,
    FAILED, UNCERTAIN, WAITING_COMPLETION, COMPLETED, CANCELLED, EXPIRED,
}
