package dev.phoneagent.data.personal

import dev.phoneagent.domain.personal.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId

internal const val MAX_PAYLOAD_BYTES = 1024 * 1024
internal const val MAX_SNAPSHOT_BYTES = 16 * 1024 * 1024
internal const val MAX_RECORDS = 4096
internal const val MAX_RECEIPTS = 16384

internal data class Row(
    val id: RecordId,
    val revision: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
    val observedAt: RecordTime,
    val source: RecordSource,
    val precision: RecordPrecision,
    val links: Set<RecordReference>,
    val payloadVersion: Int,
    val payload: ByteArray,
)

internal data class Receipt(
    val id: RecordId,
    val revision: Long,
    val deleted: Boolean,
    val fingerprint: ByteArray,
)

internal class Snapshot(
    val rows: MutableMap<RecordId, Row> = linkedMapOf(),
    val receipts: MutableMap<CommandId, Receipt> = linkedMapOf(),
) {
    // Built on demand from the freshly locked snapshot, never cached across commits.
    val sourceIndex: Map<RecordSource, RecordId> by lazy {
        rows.values.filter { it.source.externalId != null }.associate { it.source to it.id }
    }
    val deletedIds: Set<RecordId> by lazy {
        receipts.values.filter { it.deleted }.mapTo(mutableSetOf()) { it.id }
    }
}

internal class CapacityExceeded : IllegalStateException()

private class BoundedBytes(private val max: Int) : OutputStream() {
    private val bytes = ByteArrayOutputStream()
    override fun write(b: Int) {
        if (bytes.size() >= max) throw CapacityExceeded()
        bytes.write(b)
    }
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len > max - bytes.size()) throw CapacityExceeded()
        bytes.write(b, off, len)
    }
    fun toByteArray(): ByteArray = bytes.toByteArray()
}

/** Explicit format; never deserialize Java objects or untyped arbitrary classes. */
internal object SnapshotFormat {
    private const val MAGIC = 0x50415231 // PAR1
    private const val FORMAT_VERSION = 1

    fun encode(snapshot: Snapshot): ByteArray {
        if (snapshot.rows.size > MAX_RECORDS || snapshot.receipts.size > MAX_RECEIPTS) throw CapacityExceeded()
        val bytes = BoundedBytes(MAX_SNAPSHOT_BYTES)
        DataOutputStream(bytes).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(FORMAT_VERSION)
            out.writeInt(snapshot.rows.size)
            snapshot.rows.values.forEach { row ->
                out.writeUTF(row.id.value)
                out.writeLong(row.revision)
                out.instant(row.createdAt)
                out.instant(row.updatedAt)
                out.metadata(row.observedAt, row.source, row.precision, row.links)
                out.writeInt(row.payloadVersion)
                out.sizedBytes(row.payload)
            }
            out.writeInt(snapshot.receipts.size)
            snapshot.receipts.forEach { (id, receipt) ->
                out.writeUTF(id.value)
                out.writeUTF(receipt.id.value)
                out.writeLong(receipt.revision)
                out.writeBoolean(receipt.deleted)
                require(receipt.fingerprint.size == 32)
                out.write(receipt.fingerprint)
            }
        }
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): Snapshot {
        require(bytes.size <= MAX_SNAPSHOT_BYTES)
        return DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            require(input.readInt() == MAGIC)
            if (input.readInt() != FORMAT_VERSION) throw RecordStoreException(RecordStoreFailure.UNSUPPORTED_SCHEMA)
            val snapshot = Snapshot()
            val sources = mutableSetOf<Pair<RecordSourceKind, ExternalSourceId>>()
            repeat(input.count(MAX_RECORDS)) {
                val id = RecordId(input.readUTF())
                val revision = input.readLong()
                val created = input.instant()
                val updated = input.instant()
                require(revision > 0 && updated >= created)
                val time = RecordTime(input.instant(), ZoneId.of(input.readUTF()))
                val kind = RecordSourceKind.valueOf(input.readUTF())
                val external = if (input.readBoolean()) ExternalSourceId(input.readUTF()) else null
                if (external != null) require(sources.add(kind to external))
                val precision = RecordPrecision.valueOf(input.readUTF())
                val links = linkedSetOf<RecordReference>()
                repeat(input.count(64)) {
                    require(links.add(RecordReference(ContextKey(input.readUTF()), RecordId(input.readUTF()))))
                }
                val version = input.readInt().also { require(it > 0) }
                val row = Row(id, revision, created, updated, time, RecordSource(kind, external),
                    precision, links, version, input.sizedBytes())
                require(snapshot.rows.put(id, row) == null)
            }
            repeat(input.count(MAX_RECEIPTS)) {
                val commandId = CommandId(input.readUTF())
                val id = RecordId(input.readUTF())
                val revision = input.readLong().also { require(it > 0) }
                val deleted = input.readBoolean()
                val fingerprint = ByteArray(32).also(input::readFully)
                require(snapshot.receipts.put(commandId, Receipt(id, revision, deleted, fingerprint)) == null)
                if (deleted) require(id !in snapshot.rows)
            }
            require(input.read() == -1)
            snapshot
        }
    }

    fun metadataBytes(draft: RecordDraft<*>): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use {
            it.metadata(draft.observedAt, draft.source, draft.precision, draft.links)
        }
    }.toByteArray()

    private fun DataOutputStream.metadata(
        time: RecordTime, source: RecordSource, precision: RecordPrecision, links: Set<RecordReference>,
    ) {
        instant(time.instant)
        writeUTF(time.zone.id)
        writeUTF(source.kind.name)
        writeBoolean(source.externalId != null)
        source.externalId?.let { writeUTF(it.value) }
        writeUTF(precision.name)
        require(links.size <= 64)
        writeInt(links.size)
        links.sortedWith(compareBy({ it.context.value }, { it.id.value })).forEach {
            writeUTF(it.context.value)
            writeUTF(it.id.value)
        }
    }

    private fun DataOutputStream.instant(value: Instant) {
        writeLong(value.epochSecond)
        writeInt(value.nano)
    }

    private fun DataInputStream.instant(): Instant {
        val seconds = readLong()
        val nano = readInt().also { require(it in 0..999_999_999) }
        return Instant.ofEpochSecond(seconds, nano.toLong())
    }

    private fun DataInputStream.count(max: Int): Int = readInt().also { require(it in 0..max) }

    private fun DataOutputStream.sizedBytes(value: ByteArray) {
        require(value.size <= MAX_PAYLOAD_BYTES)
        writeInt(value.size)
        write(value)
    }

    private fun DataInputStream.sizedBytes(): ByteArray = ByteArray(count(MAX_PAYLOAD_BYTES)).also(::readFully)
}
