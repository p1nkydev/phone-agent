package dev.phoneagent.data.personal.schedule

import dev.phoneagent.data.personal.RecordCodec
import dev.phoneagent.domain.personal.ContextKey
import dev.phoneagent.domain.personal.RecordId
import dev.phoneagent.domain.personal.RecordReference
import dev.phoneagent.domain.personal.schedule.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Explicit v1 schema, no generic object deserialization or intent strings. */
object ScheduleCodec : RecordCodec<ScheduledTask> {
    override val version = 1

    override fun encode(value: ScheduledTask): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeUTF(value.label)
            out.writeUTF(value.spec.anchor.toString())
            out.writeUTF(value.spec.zone.id)
            out.writeUTF(value.spec.recurrence.unit.name)
            out.writeInt(value.spec.recurrence.interval)
            out.writeUTF(value.spec.overlap.name)
            out.writeUTF(value.spec.missed.name)
            out.writeInt(value.spec.graceMinutes)
            out.writeUTF(value.action.kind.name)
            val subject = value.action.subject
            out.writeBoolean(subject != null)
            subject?.let { out.writeUTF(it.context.value); out.writeUTF(it.id.value) }
            out.writeLong(value.generation)
            out.writeUTF(value.lifecycle.name)
            out.writeBoolean(value.current != null)
            value.current?.let {
                out.writeLong(it.ordinal)
                out.writeUTF(it.state.name)
                out.writeInt(it.attempts)
                out.optionalInstant(it.retryAt)
                val token = it.leaseToken
                out.writeBoolean(token != null)
                token?.let(out::writeUTF)
                out.optionalInstant(it.leaseUntil)
                out.writeBoolean(it.mayHaveDispatched)
            }
            out.writeInt(value.history.size)
            value.history.forEach {
                out.writeLong(it.generation)
                out.writeLong(it.ordinal)
                out.instant(it.dueAt)
                out.instant(it.recordedAt)
                out.writeUTF(it.outcome.name)
            }
        }
    }.toByteArray()

    override fun decode(version: Int, payload: ByteArray): ScheduledTask {
        require(version == 1 && payload.size <= 65536)
        return DataInputStream(ByteArrayInputStream(payload)).use { input ->
            val label = input.readUTF()
            val spec = ScheduleSpec(
                LocalDateTime.parse(input.readUTF()), ZoneId.of(input.readUTF()),
                Recurrence(RecurrenceUnit.valueOf(input.readUTF()), input.readInt()),
                OverlapPolicy.valueOf(input.readUTF()), MissedPolicy.valueOf(input.readUTF()), input.readInt(),
            )
            val kind = ScheduleActionKind.valueOf(input.readUTF())
            val subject = if (input.readBoolean()) RecordReference(ContextKey(input.readUTF()), RecordId(input.readUTF())) else null
            val generation = input.readLong()
            val lifecycle = ScheduleLifecycle.valueOf(input.readUTF())
            val current = if (input.readBoolean()) Occurrence(
                input.readLong(), OccurrenceState.valueOf(input.readUTF()), input.readInt(), input.optionalInstant(),
                if (input.readBoolean()) input.readUTF() else null, input.optionalInstant(), input.readBoolean(),
            ) else null
            val count = input.readInt().also { require(it in 0..64) }
            val history = List(count) {
                OccurrenceReport(input.readLong(), input.readLong(), input.instant(), input.instant(),
                    OccurrenceOutcome.valueOf(input.readUTF()))
            }
            require(input.read() == -1)
            ScheduledTask(label, spec, ScheduleAction(kind, subject), generation, lifecycle, current, history)
        }
    }

    // Retain this logical v1 identity encoding when adding a new storage schema.
    override fun canonicalIdentity(value: ScheduledTask): ByteArray = encode(value)

    private fun DataOutputStream.instant(value: Instant) {
        writeLong(value.epochSecond)
        writeInt(value.nano)
    }
    private fun DataOutputStream.optionalInstant(value: Instant?) {
        writeBoolean(value != null)
        value?.let { instant(it) }
    }
    private fun DataInputStream.instant(): Instant {
        val seconds = readLong()
        val nano = readInt().also { require(it in 0..999_999_999) }
        return Instant.ofEpochSecond(seconds, nano.toLong())
    }
    private fun DataInputStream.optionalInstant(): Instant? = if (readBoolean()) instant() else null
}
