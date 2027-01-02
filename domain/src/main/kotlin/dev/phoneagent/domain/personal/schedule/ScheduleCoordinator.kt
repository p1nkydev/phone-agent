package dev.phoneagent.domain.personal.schedule

import dev.phoneagent.domain.personal.*
import java.time.Clock
import java.time.Instant

enum class ActionAvailability { READY, PERMISSION_DENIED, OFFLINE, DISABLED }
enum class ActionResult { POSTED, APPLIED, PERMISSION_DENIED, OFFLINE, DISABLED, FAILED, UNCERTAIN }

/** Only an explicitly registered handler for the sealed action vocabulary can be invoked. */
data class ScheduledOccurrence(
    val key: OccurrenceKey,
    val dueAt: Instant,
    val label: String,
    val action: ScheduleAction,
) {
    override fun toString() = "ScheduledOccurrence(redacted)"
}

interface ScheduleActionHandler {
    /**
     * True only if the handler can safely repeat the SAME occurrence ID, including after a crash
     * between external dispatch and persisted result. Unknown real-device actions default false.
     */
    val replaySafe: Boolean get() = false

    /** Read-only availability/authorization check; no action side effects. */
    fun availability(occurrence: ScheduledOccurrence): ActionAvailability

    /** APPLIED requires confirmed result. FAILED/OFFLINE/PERMISSION_DENIED/DISABLED mean no effect;
     * return UNCERTAIN if an external effect might have occurred. */
    fun dispatch(occurrence: ScheduledOccurrence): ActionResult

    /** Optional cleanup for an obsolete result (e.g. retract a stale notification); default no-op. */
    fun obsolete(occurrence: ScheduledOccurrence, result: ActionResult) = Unit
}

fun interface ScheduleActionRegistry {
    fun handler(kind: ScheduleActionKind): ScheduleActionHandler?
}

enum class DispatchResult { NO_ACTION, STALE, CONFLICT, BLOCKED, MISSED, POSTED, APPLIED, FAILED, UNCERTAIN }

/**
 * Synchronous domain orchestration. Call on an IO dispatcher. The persisted #31 store is the
 * source of truth; an OS worker is merely a wake-up hint, not an occurrence record.
 */
class ScheduleCoordinator(
    private val repository: RecordRepository<ScheduledTask>,
    private val registry: ScheduleActionRegistry,
    private val clock: Clock = Clock.systemUTC(),
) {
    fun create(commandId: CommandId, id: RecordId, draft: RecordDraft<ScheduledTask>): MutationResult {
        val task = draft.value
        if (task.generation != 1L || task.history.isNotEmpty() || task.current != Occurrence(0) ||
            task.lifecycle !in setOf(ScheduleLifecycle.ACTIVE, ScheduleLifecycle.DISABLED))
            return MutationResult.InvalidPayload
        return repository.create(commandId, id, draft)
    }

    fun get(id: RecordId): StoredRecord<ScheduledTask>? = repository.get(id)
    fun page(after: RecordId? = null, limit: Int = 50): RecordPage<ScheduledTask> = repository.page(after, limit)

    /** Pass the previously displayed revision and pure desired transition; exact retries use same input. */
    fun change(
        commandId: CommandId, previous: StoredRecord<ScheduledTask>, next: ScheduledTask,
    ): MutationResult = repository.update(commandId, previous.id, previous.revision, previous.draft.copy(value = next))

    /**
     * An old/cancelled/rescheduled worker cannot dispatch a new task. A durable claim is committed
     * before the handler; a second worker cannot claim the same revision. Expired claims only
     * repeat when the registering handler explicitly promises stable-occurrence replay safety.
     */
    fun dispatch(expected: OccurrenceKey): DispatchResult {
        val row = repository.get(expected.taskId) ?: return DispatchResult.STALE
        val task = row.draft.value
        if (task.lifecycle != ScheduleLifecycle.ACTIVE || task.key(row.id) != expected)
            return DispatchResult.STALE
        val occurrence = requireNotNull(task.current)
        val now = clock.instant()
        val wake = task.nextWakeAt() ?: return DispatchResult.NO_ACTION
        if (now.isBefore(wake)) return DispatchResult.NO_ACTION
        val due = requireNotNull(task.spec.dueAt(occurrence.ordinal))
        val handler = registry.handler(task.action.kind)

        if (occurrence.mayHaveDispatched && handler?.replaySafe != true) {
            return persist(row, task.copy(current = occurrence.block(OccurrenceState.UNCERTAIN, null)),
                DispatchResult.UNCERTAIN)
        }
        if (occurrence.attempts >= 8) {
            val state = if (occurrence.mayHaveDispatched)
                OccurrenceState.UNCERTAIN else OccurrenceState.FAILED
            return persist(row, task.copy(current = occurrence.block(state, null)), DispatchResult.FAILED)
        }

        // A never-attempted old occurrence can be skipped. An ambiguous dispatched occurrence
        // must instead be reconciled or explicitly replayed by a replay-safe handler.
        if (occurrence.attempts == 0 && task.spec.missed == MissedPolicy.SKIP_AFTER_GRACE &&
            now.isAfter(due.plusSeconds(task.spec.graceMinutes * 60L))) {
            val next = ScheduleTransitions.finish(task, OccurrenceOutcome.MISSED, now,
                threshold = now.minusSeconds(task.spec.graceMinutes * 60L))
            return persist(row, next, DispatchResult.MISSED)
        }
        if (handler == null) return blockUnavailable(row, task, occurrence, OccurrenceState.BLOCKED_DISABLED, now)
        val input = ScheduledOccurrence(expected, due, task.label, task.action)
        val availability = try { handler.availability(input) } catch (_: Exception) { ActionAvailability.DISABLED }
        if (availability != ActionAvailability.READY) {
            val blocked = when (availability) {
                ActionAvailability.PERMISSION_DENIED -> OccurrenceState.BLOCKED_PERMISSION
                ActionAvailability.OFFLINE -> OccurrenceState.BLOCKED_OFFLINE
                else -> OccurrenceState.BLOCKED_DISABLED
            }
            return blockUnavailable(row, task, occurrence, blocked, now)
        }

        val token = CommandId.random()
        val claimed = occurrence.copy(state = OccurrenceState.CLAIMED, attempts = occurrence.attempts + 1,
            retryAt = null, leaseToken = token.value, leaseUntil = now.plusSeconds(5 * 60), mayHaveDispatched = true)
        val claim = change(token, row, task.copy(current = claimed))
        if (claim !is MutationResult.Committed || claim.replayed) return DispatchResult.CONFLICT

        // Re-read immediately before side effects; cancellation/reschedule that won meanwhile is
        // honored. An already-dispatched external action cannot be atomically undone by the store.
        val latest = repository.get(row.id) ?: return DispatchResult.STALE
        val latestTask = latest.draft.value
        if (latestTask.lifecycle != ScheduleLifecycle.ACTIVE || latestTask.key(row.id) != expected ||
            latestTask.current?.leaseToken != token.value) return DispatchResult.STALE
        val result = try { handler.dispatch(input) } catch (_: Exception) { ActionResult.UNCERTAIN }
        val finishedAt = clock.instant()
        val after = repository.get(row.id)
        val afterTask = after?.draft?.value
        if (after == null || afterTask == null || afterTask.lifecycle != ScheduleLifecycle.ACTIVE ||
            afterTask.key(row.id) != expected || afterTask.current?.leaseToken != token.value) {
            if (obsolete(afterTask, expected)) runCatching { handler.obsolete(input, result) }
            return DispatchResult.STALE
        }
        val active = requireNotNull(afterTask.current)
        val (next, report) = when (result) {
            ActionResult.POSTED -> ScheduleTransitions.finish(afterTask, OccurrenceOutcome.POSTED, finishedAt) to DispatchResult.POSTED
            ActionResult.APPLIED -> ScheduleTransitions.finish(afterTask, OccurrenceOutcome.APPLIED, finishedAt) to DispatchResult.APPLIED
            ActionResult.PERMISSION_DENIED -> afterTask.copy(current =
                active.block(OccurrenceState.BLOCKED_PERMISSION, retry(finishedAt), mayHaveDispatched = false)) to DispatchResult.BLOCKED
            ActionResult.OFFLINE -> afterTask.copy(current =
                active.block(OccurrenceState.BLOCKED_OFFLINE, retry(finishedAt), mayHaveDispatched = false)) to DispatchResult.BLOCKED
            ActionResult.DISABLED -> afterTask.copy(current =
                active.block(OccurrenceState.BLOCKED_DISABLED, retry(finishedAt), mayHaveDispatched = false)) to DispatchResult.BLOCKED
            ActionResult.FAILED -> afterTask.copy(current =
                active.block(OccurrenceState.FAILED, retry(finishedAt).takeIf { handler.replaySafe }, mayHaveDispatched = false)) to DispatchResult.FAILED
            ActionResult.UNCERTAIN -> afterTask.copy(current =
                active.block(OccurrenceState.UNCERTAIN, retry(finishedAt).takeIf { handler.replaySafe })) to DispatchResult.UNCERTAIN
        }
        val saved = persist(after, next, report)
        if (saved == DispatchResult.CONFLICT) {
            val latest = repository.get(row.id)?.draft?.value
            if (obsolete(latest, expected)) {
                runCatching { handler.obsolete(input, result) }
            }
        }
        return saved
    }

    private fun obsolete(task: ScheduledTask?, key: OccurrenceKey): Boolean {
        if (task == null || task.generation != key.generation ||
            task.lifecycle in setOf(ScheduleLifecycle.CANCELLED, ScheduleLifecycle.DISABLED)) return true
        val report = task.history.lastOrNull { it.generation == key.generation && it.ordinal == key.ordinal }
        // A second replay-safe worker may have already committed this same successful occurrence.
        // Do not cancel its legitimate notification just because the first lease became stale.
        if (report != null) return report.outcome !in setOf(OccurrenceOutcome.POSTED, OccurrenceOutcome.APPLIED)
        return task.key(key.taskId) != key
    }

    // Polling an unchanged unavailable condition must not consume a new durable command receipt.
    // The worker/backoff (or explicit user retry) wakes again using the persisted same occurrence.
    private fun blockUnavailable(
        row: StoredRecord<ScheduledTask>, task: ScheduledTask, occurrence: Occurrence,
        state: OccurrenceState, now: Instant,
    ): DispatchResult {
        if (occurrence.state == state && occurrence.retryAt != null) return DispatchResult.BLOCKED
        return persist(row, task.copy(current = occurrence.block(state, retry(now))), DispatchResult.BLOCKED)
    }

    private fun persist(row: StoredRecord<ScheduledTask>, next: ScheduledTask, result: DispatchResult): DispatchResult =
        if (change(CommandId.random(), row, next) is MutationResult.Committed) result else DispatchResult.CONFLICT

    private fun retry(now: Instant) = now.plusSeconds(15 * 60)

    private fun Occurrence.block(
        state: OccurrenceState, retryAt: Instant?, mayHaveDispatched: Boolean = this.mayHaveDispatched,
    ): Occurrence = copy(state = state, retryAt = retryAt, leaseToken = null, leaseUntil = null,
        mayHaveDispatched = mayHaveDispatched)
}
