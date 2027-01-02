package dev.phoneagent.data.personal.schedule

import dev.phoneagent.data.personal.PersonalRecordStore
import dev.phoneagent.domain.personal.*
import dev.phoneagent.domain.personal.schedule.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.spec.SecretKeySpec

class SchedulePersistenceTest {
    @get:Rule val folder = TemporaryFolder()

    private class TestClock(var time: Instant) : Clock() {
        override fun instant() = time
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(time, zone)
    }
    private val clock = TestClock(Instant.parse("2027-01-02T12:00:00Z"))
    private val zone = ZoneId.of("Europe/Kyiv")
    private val id = RecordId("synthetic_schedule")
    private val crypto = SecretKeySpec(ByteArray(32) { 17 }, "AES")

    private class Handler(
        override val replaySafe: Boolean = true,
        var available: ActionAvailability = ActionAvailability.READY,
        var result: ActionResult = ActionResult.POSTED,
    ) : ScheduleActionHandler {
        val calls = AtomicInteger()
        val keys = mutableListOf<OccurrenceKey>()
        override fun availability(occurrence: ScheduledOccurrence) = available
        override fun dispatch(occurrence: ScheduledOccurrence): ActionResult {
            calls.incrementAndGet()
            synchronized(keys) { keys.add(occurrence.key) }
            return result
        }
    }

    private fun repository() = PersonalRecordStore(folder.root.toPath(), ContextKey("test_scheduler"),
        ScheduleCodec, crypto, clock)

    private fun coordinator(handler: ScheduleActionHandler? = null) =
        ScheduleCoordinator(repository(), ScheduleActionRegistry { handler }, clock)

    private fun task(
        start: Instant = clock.instant(), recurrence: Recurrence = Recurrence(RecurrenceUnit.ONCE),
        missed: MissedPolicy = MissedPolicy.FIRE_ONCE, action: ScheduleAction = ScheduleAction(ScheduleActionKind.REMINDER),
    ) = ScheduledTask("Synthetic reminder", ScheduleSpec(start.atZone(zone).toLocalDateTime(), zone,
        recurrence, missed = missed), action)

    private fun create(scheduler: ScheduleCoordinator, task: ScheduledTask) = scheduler.create(CommandId("create"), id,
        RecordDraft(task, RecordTime(clock.instant(), zone), RecordSource(RecordSourceKind.OWNER), RecordPrecision.EXACT))

    @Test fun restartDispatchAndDuplicateOccurrencePostOnlyOnce() {
        val handler = Handler()
        val first = coordinator(handler)
        assertTrue(create(first, task()) is MutationResult.Committed)
        val key = first.get(id)!!.draft.value.key(id)!!
        assertEquals(DispatchResult.POSTED, coordinator(handler).dispatch(key))
        val posted = coordinator(handler).get(id)!!.draft.value
        assertEquals(ScheduleLifecycle.WAITING_COMPLETION, posted.lifecycle)
        assertEquals(OccurrenceOutcome.POSTED, posted.history.single().outcome)
        assertEquals(DispatchResult.STALE, coordinator(handler).dispatch(key))
        assertEquals(1, handler.calls.get())
        val latest = coordinator(handler).get(id)!!
        val complete = ScheduleTransitions.complete(latest.draft.value, key.generation, key.ordinal, clock.instant())!!
        assertTrue(coordinator(handler).change(CommandId("complete"), latest, complete) is MutationResult.Committed)
        assertEquals(ScheduleLifecycle.COMPLETED, coordinator(handler).get(id)!!.draft.value.lifecycle)
    }

    @Test fun offlineDeniedDisabledAndExplicitRetryAreVisibleWithoutRepeatedWrites() {
        val handler = Handler(available = ActionAvailability.OFFLINE)
        val scheduler = coordinator(handler)
        create(scheduler, task())
        val key = scheduler.get(id)!!.draft.value.key(id)!!
        assertEquals(DispatchResult.BLOCKED, scheduler.dispatch(key))
        val blocked = coordinator(handler).get(id)!!
        assertEquals(TaskTiming.OFFLINE, blocked.draft.value.timing(clock.instant()))
        clock.time = clock.time.plusSeconds(901)
        assertEquals(DispatchResult.BLOCKED, coordinator(handler).dispatch(key))
        assertEquals(blocked.revision, coordinator(handler).get(id)!!.revision)
        handler.available = ActionAvailability.PERMISSION_DENIED
        assertEquals(DispatchResult.BLOCKED, coordinator(handler).dispatch(key))
        val denied = coordinator(handler).get(id)!!
        assertEquals(TaskTiming.PERMISSION_DENIED, denied.draft.value.timing(clock.instant()))
        assertEquals(0, handler.calls.get())
        handler.available = ActionAvailability.READY
        val retry = ScheduleTransitions.retryBlocked(denied.draft.value, clock.instant())!!
        assertTrue(coordinator(handler).change(CommandId("retry"), denied, retry) is MutationResult.Committed)
        assertEquals(DispatchResult.POSTED, coordinator(handler).dispatch(key))
        assertEquals(1, handler.calls.get())
    }

    @Test fun unknownDomainActionCannotDispatchAndCancellationInvalidatesWake() {
        val scheduler = coordinator()
        val action = ScheduleAction(ScheduleActionKind.VACUUM, RecordReference(ContextKey("vacuum"), RecordId("synthetic")))
        create(scheduler, task(action = action))
        val key = scheduler.get(id)!!.draft.value.key(id)!!
        assertEquals(DispatchResult.BLOCKED, scheduler.dispatch(key))
        val row = coordinator().get(id)!!
        assertEquals(TaskTiming.DISABLED, row.draft.value.timing(clock.instant()))
        val cancelled = ScheduleTransitions.cancel(row.draft.value, clock.instant())
        assertTrue(scheduler.change(CommandId("cancel"), row, cancelled) is MutationResult.Committed)
        val handler = Handler()
        assertEquals(DispatchResult.STALE, coordinator(handler).dispatch(key))
        assertEquals(0, handler.calls.get())
        val previous = coordinator(handler).get(id)!!
        val next = ScheduleTransitions.reschedule(previous.draft.value,
            ScheduleSpec(clock.instant().plusSeconds(60).atZone(zone).toLocalDateTime(), zone), clock.instant())
        assertTrue(scheduler.change(CommandId("reschedule"), previous, next) is MutationResult.Committed)
        assertEquals(DispatchResult.STALE, coordinator(handler).dispatch(key))
        assertEquals(DispatchResult.NO_ACTION, coordinator(handler).dispatch(next.key(id)!!))
    }

    @Test fun expiredNotificationClaimDoesNotRepostAfterPotentiallyDismissedCard() {
        val handler = Handler(replaySafe = false)
        val scheduler = coordinator(handler)
        // The old process may have submitted a notification that was later dismissed before
        // recording POSTED. The new process cannot distinguish that from a pre-dispatch crash.
        val claimed = task().copy(current = Occurrence(0, OccurrenceState.CLAIMED, attempts = 1,
            leaseToken = "old_lease", leaseUntil = clock.instant().minusSeconds(1), mayHaveDispatched = true))
        // Simulate a process dying immediately after a previously persisted claim.
        repository().create(CommandId("synthetic_claim"), id, RecordDraft(claimed,
            RecordTime(clock.instant(), zone), RecordSource(RecordSourceKind.OWNER), RecordPrecision.EXACT))
        val key = claimed.key(id)!!
        assertEquals(DispatchResult.UNCERTAIN, coordinator(handler).dispatch(key))
        assertEquals(0, handler.calls.get())
        val after = coordinator(handler).get(id)!!.draft.value
        assertEquals(TaskTiming.UNCERTAIN, after.timing(clock.instant()))
        assertNull(after.nextWakeAt())

        val previous = scheduler.get(id)!!
        val next = ScheduleTransitions.reschedule(previous.draft.value, previous.draft.value.spec, clock.instant())
            .copy(current = claimed.current)
        assertTrue(scheduler.change(CommandId("synthetic_restart"), previous, next) is MutationResult.Committed)
        val replay = Handler(replaySafe = true)
        assertEquals(DispatchResult.POSTED, coordinator(replay).dispatch(next.key(id)!!))
        assertEquals(listOf(next.key(id)), replay.keys)
    }

    @Test fun concurrentWorkersCannotDispatchSameLiveClaim() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val handler = object : ScheduleActionHandler {
            override val replaySafe = true
            override fun availability(occurrence: ScheduledOccurrence) = ActionAvailability.READY
            override fun dispatch(occurrence: ScheduledOccurrence): ActionResult {
                calls.incrementAndGet()
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return ActionResult.POSTED
            }
        }
        val scheduler = coordinator(handler)
        create(scheduler, task())
        val key = scheduler.get(id)!!.draft.value.key(id)!!
        val pool = Executors.newSingleThreadExecutor()
        try {
            val first = pool.submit<DispatchResult> { coordinator(handler).dispatch(key) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(DispatchResult.NO_ACTION, coordinator(handler).dispatch(key))
            release.countDown()
            assertEquals(DispatchResult.POSTED, first.get(5, TimeUnit.SECONDS))
            assertEquals(1, calls.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun cancellationDuringNotificationDispatchRetractsObsoletePost() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val retracted = AtomicInteger()
        val handler = object : ScheduleActionHandler {
            override val replaySafe = true
            override fun availability(occurrence: ScheduledOccurrence) = ActionAvailability.READY
            override fun dispatch(occurrence: ScheduledOccurrence): ActionResult {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                return ActionResult.POSTED
            }
            override fun obsolete(occurrence: ScheduledOccurrence, result: ActionResult) {
                if (result == ActionResult.POSTED) retracted.incrementAndGet()
            }
        }
        val scheduler = coordinator(handler)
        create(scheduler, task())
        val key = scheduler.get(id)!!.draft.value.key(id)!!
        val pool = Executors.newSingleThreadExecutor()
        try {
            val first = pool.submit<DispatchResult> { coordinator(handler).dispatch(key) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val active = scheduler.get(id)!!
            assertTrue(scheduler.change(CommandId("cancel_claim"), active,
                ScheduleTransitions.cancel(active.draft.value, clock.instant())) is MutationResult.Committed)
            release.countDown()
            assertEquals(DispatchResult.STALE, first.get(5, TimeUnit.SECONDS))
            assertEquals(1, retracted.get())
            assertEquals(ScheduleLifecycle.CANCELLED, scheduler.get(id)!!.draft.value.lifecycle)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun missedRecurringRunsAreCoalescedOrSkippedWithoutDispatchStorm() {
        val handler = Handler()
        val scheduler = coordinator(handler)
        val threeDaysAgo = clock.instant().minusSeconds(3 * 86400L + 3600)
        create(scheduler, task(threeDaysAgo, Recurrence(RecurrenceUnit.DAYS), MissedPolicy.SKIP_AFTER_GRACE))
        val key = scheduler.get(id)!!.draft.value.key(id)!!
        assertEquals(DispatchResult.MISSED, coordinator(handler).dispatch(key))
        val missed = scheduler.get(id)!!
        assertEquals(OccurrenceOutcome.MISSED, missed.draft.value.history.single().outcome)
        assertEquals(4L, missed.draft.value.current!!.ordinal)
        assertEquals(0, handler.calls.get())

        val fireOnce = task(threeDaysAgo, Recurrence(RecurrenceUnit.DAYS), MissedPolicy.FIRE_ONCE)
        val next = ScheduleTransitions.reschedule(missed.draft.value, fireOnce.spec, clock.instant())
        assertTrue(scheduler.change(CommandId("fire_once"), missed, next) is MutationResult.Committed)
        assertEquals(DispatchResult.POSTED, coordinator(handler).dispatch(next.key(id)!!))
        val after = coordinator(handler).get(id)!!.draft.value
        assertEquals(4L, after.current!!.ordinal)
        assertEquals(1, handler.calls.get())
        assertEquals(DispatchResult.NO_ACTION, coordinator(handler).dispatch(after.key(id)!!))
    }

    @Test fun disableAndEnableDoNotDuplicateExistingWorkAndCodecRoundTrips() {
        val handler = Handler()
        val scheduler = coordinator(handler)
        val value = task()
        assertEquals(value, ScheduleCodec.decode(1, ScheduleCodec.encode(value)))
        assertThrows(IllegalArgumentException::class.java) { ScheduleCodec.decode(2, ScheduleCodec.encode(value)) }
        create(scheduler, value)
        val row = scheduler.get(id)!!
        val disabled = ScheduleTransitions.disable(row.draft.value)
        assertTrue(scheduler.change(CommandId("disable"), row, disabled) is MutationResult.Committed)
        val key = disabled.key(id)!!
        assertEquals(DispatchResult.STALE, coordinator(handler).dispatch(key))
        val latest = scheduler.get(id)!!
        assertEquals(TaskTiming.DISABLED, latest.draft.value.timing(clock.instant()))
        assertTrue(scheduler.change(CommandId("enable"), latest,
            ScheduleTransitions.enable(latest.draft.value)) is MutationResult.Committed)
        assertEquals(DispatchResult.POSTED, coordinator(handler).dispatch(key))
        assertEquals(1, handler.calls.get())
    }
}
