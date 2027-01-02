package dev.phoneagent.domain.personal.schedule

import dev.phoneagent.domain.personal.RecordId
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleModelsTest {
    private val kyiv = ZoneId.of("Europe/Kyiv")
    private val start = LocalDateTime.parse("2026-01-31T09:00:00")
    private val now = start.atZone(kyiv).toInstant()

    @Test fun anchoredMonthlyRecurrenceDoesNotDrift() {
        val spec = ScheduleSpec(start, recurrence = Recurrence(RecurrenceUnit.MONTHS))
        assertEquals(LocalDateTime.parse("2026-02-28T09:00:00"), spec.dueAt(1)!!.atZone(kyiv).toLocalDateTime())
        assertEquals(LocalDateTime.parse("2026-03-31T09:00:00"), spec.dueAt(2)!!.atZone(kyiv).toLocalDateTime())
        assertEquals(2L, spec.firstAtOrAfter(spec.dueAt(1)!!.plusNanos(1)))
        assertNull(ScheduleSpec(start).dueAt(1))
        assertNull(ScheduleSpec(start).firstAtOrAfter(now.plusSeconds(1)))
    }

    @Test fun daylightSavingGapAndOverlapHaveExplicitResolution() {
        val gap = LocalDateTime.parse("2026-03-29T03:30:00")
        assertTrue(kyiv.rules.getValidOffsets(gap).isEmpty())
        val gapDue = ScheduleSpec(gap, kyiv).dueAt(0)!!
        assertEquals(LocalDateTime.parse("2026-03-29T04:30:00"), gapDue.atZone(kyiv).toLocalDateTime())
        val overlap = LocalDateTime.parse("2026-10-25T03:30:00")
        assertEquals(2, kyiv.rules.getValidOffsets(overlap).size)
        val early = ScheduleSpec(overlap, kyiv, overlap = OverlapPolicy.EARLIER).dueAt(0)!!
        val late = ScheduleSpec(overlap, kyiv, overlap = OverlapPolicy.LATER).dueAt(0)!!
        assertEquals(3600L, late.epochSecond - early.epochSecond)
        assertEquals(overlap, early.atZone(kyiv).toLocalDateTime())
        assertEquals(overlap, late.atZone(kyiv).toLocalDateTime())
        val daily = ScheduleSpec(LocalDateTime.parse("2026-03-28T09:00"), kyiv, Recurrence(RecurrenceUnit.DAYS))
        assertEquals(23L * 3600L, daily.dueAt(1)!!.epochSecond - daily.dueAt(0)!!.epochSecond)
        assertEquals(9, daily.dueAt(1)!!.atZone(kyiv).hour)
    }

    @Test fun recurrenceSearchPropertyAcrossManyDatesAndIntervals() {
        for (unit in listOf(RecurrenceUnit.DAYS, RecurrenceUnit.WEEKS, RecurrenceUnit.MONTHS)) {
            for (interval in listOf(1, 2, 5, 13)) {
                val spec = ScheduleSpec(start, kyiv, Recurrence(unit, interval))
                for (ordinal in 0L..128L) {
                    val current = spec.dueAt(ordinal)!!
                    val next = spec.dueAt(ordinal + 1)!!
                    assertTrue(next.isAfter(current))
                    assertEquals(ordinal, spec.firstAtOrAfter(current))
                    assertEquals(ordinal + 1, spec.firstAtOrAfter(current.plusNanos(1)))
                    assertEquals(ordinal + 1, spec.firstAtOrAfter(current, ordinal + 1))
                }
            }
        }
    }

    @Test fun explicitCompletionAndCancellationNeverTargetLaterOccurrence() {
        val task = ScheduledTask("Synthetic reminder", ScheduleSpec(start, recurrence = Recurrence(RecurrenceUnit.DAYS)),
            ScheduleAction(ScheduleActionKind.REMINDER))
        assertEquals(TaskTiming.UPCOMING, task.timing(now.minusSeconds(1)))
        assertEquals(TaskTiming.DUE, task.timing(now))
        assertEquals(TaskTiming.OVERDUE, task.timing(now.plusSeconds(901)))
        val key = task.key(RecordId("test_task"))!!
        val done = ScheduleTransitions.complete(task, key.generation, key.ordinal, now)!!
        assertEquals(1L, done.current!!.ordinal)
        assertEquals(OccurrenceOutcome.COMPLETED, done.history.single().outcome)
        assertEquals(done, ScheduleTransitions.complete(done, key.generation, key.ordinal, now))
        val cancelled = ScheduleTransitions.cancel(done, now)
        assertNull(cancelled.nextWakeAt())
        assertEquals(ScheduleLifecycle.CANCELLED, cancelled.lifecycle)
        val rescheduled = ScheduleTransitions.reschedule(cancelled, ScheduleSpec(start.plusDays(3)), now)
        assertNotEquals(key.opaqueId, rescheduled.key(key.taskId)!!.opaqueId)
        assertEquals(key.opaqueId, OccurrenceKey(key.taskId, key.generation, key.ordinal).opaqueId)
    }

    @Test fun invalidRulesAndArbitraryDomainActionWithoutSubjectRejected() {
        assertThrows(IllegalArgumentException::class.java) { Recurrence(RecurrenceUnit.ONCE, 2) }
        assertThrows(IllegalArgumentException::class.java) { Recurrence(RecurrenceUnit.DAYS, 0) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleAction(ScheduleActionKind.VACUUM) }
        assertThrows(IllegalArgumentException::class.java) { ScheduleSpec(start, graceMinutes = -1) }
        assertThrows(IllegalArgumentException::class.java) { Occurrence(1, OccurrenceState.CLAIMED) }
    }
}
