package dev.phoneagent.domain.personal.schedule

import java.time.Instant

/** Pure transitions; callers commit desired values via optimistic RecordRepository revision. */
object ScheduleTransitions {
    private fun reports(task: ScheduledTask, outcome: OccurrenceOutcome, now: Instant): List<OccurrenceReport> {
        val current = task.current ?: return task.history
        return (task.history + OccurrenceReport(task.generation, current.ordinal,
            requireNotNull(task.spec.dueAt(current.ordinal)), now, outcome)).takeLast(64)
    }

    fun reschedule(task: ScheduledTask, spec: ScheduleSpec, now: Instant): ScheduledTask =
        task.copy(spec = spec, generation = Math.addExact(task.generation, 1),
            lifecycle = ScheduleLifecycle.ACTIVE, current = Occurrence(0),
            history = reports(task, OccurrenceOutcome.CANCELLED, now))

    fun cancel(task: ScheduledTask, now: Instant): ScheduledTask =
        task.copy(lifecycle = ScheduleLifecycle.CANCELLED, current = null,
            history = reports(task, OccurrenceOutcome.CANCELLED, now))

    /** A live/uncertain external claim cannot disappear into a silent retry when disabled/re-enabled. */
    fun disable(task: ScheduledTask): ScheduledTask {
        require(task.lifecycle == ScheduleLifecycle.ACTIVE)
        val current = requireNotNull(task.current)
        return task.copy(lifecycle = ScheduleLifecycle.DISABLED, current = if (current.state == OccurrenceState.CLAIMED)
            current.copy(state = OccurrenceState.UNCERTAIN, leaseToken = null, leaseUntil = null, retryAt = null)
        else current)
    }

    fun enable(task: ScheduledTask): ScheduledTask {
        require(task.lifecycle == ScheduleLifecycle.DISABLED)
        return task.copy(lifecycle = ScheduleLifecycle.ACTIVE)
    }

    /** Explicit owner retry after permissions/network change; never clears an uncertain claim. */
    fun retryBlocked(task: ScheduledTask, now: Instant): ScheduledTask? {
        if (task.lifecycle != ScheduleLifecycle.ACTIVE) return null
        val current = task.current ?: return null
        if (current.state !in setOf(OccurrenceState.BLOCKED_PERMISSION, OccurrenceState.BLOCKED_OFFLINE,
                OccurrenceState.BLOCKED_DISABLED) || current.attempts >= 8) return null
        return task.copy(current = current.copy(retryAt = now))
    }

    internal fun finish(
        task: ScheduledTask, outcome: OccurrenceOutcome, now: Instant,
        minimumNext: Long = requireNotNull(task.current).ordinal + 1,
        threshold: Instant = now.plusNanos(1),
    ): ScheduledTask {
        val next = task.spec.firstAtOrAfter(threshold, minimumNext)
        val lifecycle = if (next != null) {
            if (task.lifecycle == ScheduleLifecycle.DISABLED) ScheduleLifecycle.DISABLED else ScheduleLifecycle.ACTIVE
        } else when (outcome) {
            OccurrenceOutcome.POSTED -> ScheduleLifecycle.WAITING_COMPLETION
            OccurrenceOutcome.APPLIED, OccurrenceOutcome.COMPLETED -> ScheduleLifecycle.COMPLETED
            OccurrenceOutcome.CANCELLED -> ScheduleLifecycle.CANCELLED
            OccurrenceOutcome.MISSED -> ScheduleLifecycle.EXPIRED
        }
        return task.copy(lifecycle = lifecycle, current = next?.let { Occurrence(it) },
            history = reports(task, outcome, now))
    }

    /** Complete only the explicit occurrence, not a later recurring occurrence by mistake. */
    fun complete(task: ScheduledTask, generation: Long, ordinal: Long, now: Instant): ScheduledTask? {
        if (task.generation == generation && task.current?.ordinal == ordinal) {
            return finish(task, OccurrenceOutcome.COMPLETED, now)
        }
        val index = task.history.indexOfFirst { it.generation == generation && it.ordinal == ordinal }
        if (index < 0) return null
        val previous = task.history[index]
        if (previous.outcome == OccurrenceOutcome.COMPLETED) return task
        if (previous.outcome != OccurrenceOutcome.POSTED) return null
        val nextHistory = task.history.toMutableList().apply {
            this[index] = previous.copy(outcome = OccurrenceOutcome.COMPLETED, recordedAt = now)
        }
        return task.copy(history = nextHistory,
            lifecycle = if (task.lifecycle == ScheduleLifecycle.WAITING_COMPLETION && task.generation == generation)
                ScheduleLifecycle.COMPLETED else task.lifecycle)
    }
}
