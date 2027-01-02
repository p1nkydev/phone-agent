package dev.phoneagent.data.personal

import dev.phoneagent.domain.personal.*
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Clock
import javax.crypto.SecretKey

/**
 * Typed, bounded, per-context repository. File and receipt transaction is one locked snapshot
 * replacement; no caches, so different instances observe each other's committed writes.
 */
class PersonalRecordStore<T> internal constructor(
    directory: Path,
    private val context: ContextKey,
    private val codec: RecordCodec<T>,
    secretKey: SecretKey,
    private val clock: Clock,
) : RecordRepository<T> {
    init { require(codec.version > 0) { "Invalid codec version" } }
    private val file = EncryptedSnapshotFile(directory.resolve(context.value + ".records"), context, secretKey)

    override fun create(commandId: CommandId, id: RecordId, draft: RecordDraft<T>): MutationResult =
        write("create", commandId, id, 0, draft) { snapshot ->
            if (id in snapshot.rows || id in snapshot.deletedIds) {
                return@write MutationResult.IdAlreadyExists
            }
            if (snapshot.hasSource(draft.source)) return@write MutationResult.DuplicateSource
            if (snapshot.rows.size >= MAX_RECORDS) return@write MutationResult.CapacityReached
            val payload = encode(draft.value) ?: return@write MutationResult.InvalidPayload
            val now = clock.instant()
            snapshot.rows[id] = Row(id, 1, now, now, draft.observedAt, draft.source, draft.precision,
                draft.links.toSet(), codec.version, payload)
            MutationResult.Committed(id, 1, false)
        }

    override fun update(
        commandId: CommandId, id: RecordId, expectedRevision: Long, draft: RecordDraft<T>,
    ): MutationResult {
        if (expectedRevision <= 0) return MutationResult.InvalidPayload
        return write("update", commandId, id, expectedRevision, draft) { snapshot ->
            val previous = snapshot.rows[id] ?: return@write MutationResult.NotFound
            if (previous.revision != expectedRevision) {
                return@write MutationResult.RevisionConflict(previous.revision)
            }
            if (previous.revision == Long.MAX_VALUE) return@write MutationResult.CapacityReached
            if (snapshot.hasSource(draft.source, except = id)) return@write MutationResult.DuplicateSource
            val payload = encode(draft.value) ?: return@write MutationResult.InvalidPayload
            val revision = previous.revision + 1
            snapshot.rows[id] = previous.copy(revision = revision,
                updatedAt = maxOf(clock.instant(), previous.updatedAt),
                observedAt = draft.observedAt, source = draft.source, precision = draft.precision,
                links = draft.links.toSet(), payloadVersion = codec.version, payload = payload)
            MutationResult.Committed(id, revision, false)
        }
    }

    override fun delete(commandId: CommandId, id: RecordId, expectedRevision: Long): MutationResult {
        if (expectedRevision <= 0) return MutationResult.InvalidPayload
        return write("delete", commandId, id, expectedRevision, null) { snapshot ->
            val previous = snapshot.rows[id] ?: return@write MutationResult.NotFound
            if (previous.revision != expectedRevision) {
                return@write MutationResult.RevisionConflict(previous.revision)
            }
            if (previous.revision == Long.MAX_VALUE) return@write MutationResult.CapacityReached
            snapshot.rows.remove(id)
            MutationResult.Committed(id, previous.revision + 1, false)
        }
    }

    override fun get(id: RecordId): StoredRecord<T>? =
        file.locked { file.load().rows[id]?.let(::decodeRow) }

    override fun getBySource(source: RecordSource): StoredRecord<T>? {
        if (source.externalId == null) return null
        return file.locked {
            val snapshot = file.load()
            snapshot.sourceIndex[source]?.let { snapshot.rows[it]?.let(::decodeRow) }
        }
    }

    override fun page(after: RecordId?, limit: Int): RecordPage<T> {
        require(limit in 1..200) { "Invalid page size" }
        return file.locked {
            val keys = file.load().let { snapshot ->
                val matching = snapshot.rows.keys.asSequence()
                    .filter { after == null || it.value > after.value }
                    .sortedBy { it.value }.take(limit + 1).toList()
                val selected = matching.take(limit)
                RecordPage(selected.map { decodeRow(snapshot.rows.getValue(it)) },
                    selected.lastOrNull()?.takeIf { matching.size > limit })
            }
            keys
        }
    }

    override fun migrate(): Int = file.locked {
        val snapshot = file.load()
        assertCompatible(snapshot)
        var count = 0
        val replacements = linkedMapOf<RecordId, Row>()
        snapshot.rows.forEach { (id, row) ->
            if (row.payloadVersion < codec.version) {
                val value = decodeRow(row).draft.value
                val payload = encode(value) ?: throw RecordStoreException(RecordStoreFailure.CORRUPT)
                replacements[id] = row.copy(payloadVersion = codec.version, payload = payload)
                count++
            }
        }
        if (count > 0) {
            snapshot.rows.putAll(replacements)
            try { file.save(snapshot) } catch (_: CapacityExceeded) {
                throw RecordStoreException(RecordStoreFailure.CAPACITY)
            }
        }
        count
    }

    override fun erase() = file.locked { file.erase() }

    private fun Snapshot.hasSource(source: RecordSource, except: RecordId? = null): Boolean =
        source.externalId != null && sourceIndex[source]?.let { it != except } == true

    private fun assertCompatible(snapshot: Snapshot) {
        if (snapshot.rows.values.any { it.payloadVersion > codec.version }) {
            throw RecordStoreException(RecordStoreFailure.UNSUPPORTED_SCHEMA)
        }
    }

    private fun encode(value: T): ByteArray? = try {
        codec.encode(value).also { require(it.size <= MAX_PAYLOAD_BYTES) }
    } catch (_: Exception) {
        null
    }

    private fun decodeRow(row: Row): StoredRecord<T> {
        if (row.payloadVersion > codec.version) throw RecordStoreException(RecordStoreFailure.UNSUPPORTED_SCHEMA)
        val value = try {
            codec.decode(row.payloadVersion, row.payload.copyOf())
        } catch (_: Exception) {
            throw RecordStoreException(RecordStoreFailure.CORRUPT)
        }
        return StoredRecord(row.id, row.revision, row.createdAt, row.updatedAt,
            RecordDraft(value, row.observedAt, row.source, row.precision, row.links.toSet()))
    }

    private fun write(
        operation: String, commandId: CommandId, id: RecordId, expectedRevision: Long,
        draft: RecordDraft<T>?, mutate: (Snapshot) -> MutationResult,
    ): MutationResult {
        val fingerprint = fingerprint(operation, id, expectedRevision, draft)
            ?: return MutationResult.InvalidPayload
        return file.locked {
            val snapshot = file.load()
            snapshot.receipts[commandId]?.let { receipt ->
                return@locked if (MessageDigest.isEqual(receipt.fingerprint, fingerprint))
                    MutationResult.Committed(receipt.id, receipt.revision, true)
                else MutationResult.CommandConflict
            }
            assertCompatible(snapshot)
            if (snapshot.receipts.size >= MAX_RECEIPTS) return@locked MutationResult.CapacityReached
            val result = mutate(snapshot)
            if (result is MutationResult.Committed) {
                snapshot.receipts[commandId] = Receipt(result.id, result.revision, operation == "delete", fingerprint)
                try { file.save(snapshot) } catch (_: CapacityExceeded) {
                    return@locked MutationResult.CapacityReached
                }
            }
            result
        }
    }

    private fun fingerprint(operation: String, id: RecordId, expectedRevision: Long, draft: RecordDraft<T>?): ByteArray? {
        return try {
            val header = ByteArrayOutputStream().also { bytes ->
                DataOutputStream(bytes).use {
                    it.writeUTF("personal-command/1")
                    it.writeUTF(context.value)
                    it.writeUTF(operation)
                    it.writeUTF(id.value)
                    it.writeLong(expectedRevision)
                }
            }.toByteArray()
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(header)
            if (draft != null) {
                val metadata = SnapshotFormat.metadataBytes(draft)
                val identity = codec.canonicalIdentity(draft.value)
                try {
                    require(identity.size <= MAX_PAYLOAD_BYTES)
                    digest.update(ByteBuffer.allocate(4).putInt(metadata.size).array())
                    digest.update(metadata)
                    digest.update(ByteBuffer.allocate(4).putInt(identity.size).array())
                    digest.update(identity)
                } finally {
                    identity.fill(0)
                }
            }
            digest.digest()
        } catch (_: Exception) {
            null
        }
    }
}
