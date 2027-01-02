package dev.phoneagent.domain.personal

import java.time.Clock
import java.time.Instant

/** A closed, versioned bridge contract. Contexts must own their typed payload codecs. */
data class RecordBridgeEnvelope(
    val commandId: CommandId,
    val deviceId: String,
    val context: ContextKey,
    val expiresAt: Instant,
    val version: Int,
) {
    override fun toString() = "RecordBridgeEnvelope(redacted)"
}

sealed interface RecordBridgeOperation<T> {
    data class Create<T>(val id: RecordId, val draft: RecordDraft<T>) : RecordBridgeOperation<T>
    data class Get<T>(val id: RecordId) : RecordBridgeOperation<T>
    data class Update<T>(val id: RecordId, val revision: Long, val draft: RecordDraft<T>) : RecordBridgeOperation<T>
    data class Delete<T>(val id: RecordId, val revision: Long) : RecordBridgeOperation<T>
    data class ListRecords<T>(
        val after: RecordId? = null,
        val limit: Int = 10,
        val from: Instant? = null,
        val to: Instant? = null,
    ) : RecordBridgeOperation<T> {
        init {
            require(limit in 1..20)
            require(from == null || to == null || from < to)
        }
    }
}

enum class RecordBridgeCode(val wire: String) {
    UNAUTHORIZED("unauthorized"), UNSUPPORTED_SCOPE("unsupported_scope"),
    INVALID_COMMAND("invalid_command"), INVALID_PAYLOAD("invalid_payload"),
    REVISION_CONFLICT("revision_conflict"), NOT_FOUND("not_found"),
    DUPLICATE_SOURCE("duplicate_source"), ID_ALREADY_EXISTS("id_already_exists"),
    CAPACITY("capacity"), STORE_UNAVAILABLE("store_unavailable"), COMMAND_CONFLICT("command_conflict"),
}

sealed interface RecordBridgeReport<T> {
    data class Committed<T>(val id: RecordId, val revision: Long, val replayed: Boolean) : RecordBridgeReport<T>
    data class Found<T>(val record: StoredRecord<T>) : RecordBridgeReport<T>
    data class Page<T>(val records: List<StoredRecord<T>>, val nextAfter: RecordId?) : RecordBridgeReport<T>
    data class Conflict<T>(val revision: Long) : RecordBridgeReport<T>
    data class Failed<T>(val code: RecordBridgeCode) : RecordBridgeReport<T>
    class Expired<T> : RecordBridgeReport<T>
}

const val RECORD_BRIDGE_VERSION = 1
const val MAX_WIRE_REVISION = 9_007_199_254_740_991L
private const val MAX_FUTURE_EXPIRY_SECONDS = 300L

/** A payload-free marker valid only within the same observed Android boot. */
data class RecordBridgeEraseBarrier(
    val bootIdentity: Int?,
    val sinceElapsedMs: Long,
    val notBeforeElapsedMs: Long,
) {
    init {
        require(sinceElapsedMs >= 0 && notBeforeElapsedMs == Math.addExact(sinceElapsedMs, RecordBridgeErasePolicy.COOLDOWN_MS))
        require(bootIdentity == null || bootIdentity >= 0)
    }
}

/** Guard explicit fixture erasure against receipt loss while redelivery is possible. */
object RecordBridgeErasePolicy {
    // Covers the accepted expiry bound plus network round-trip/delivery margin.
    const val COOLDOWN_MS = 360_000L

    fun afterPoll(nowElapsedMs: Long, bootIdentity: Int?): RecordBridgeEraseBarrier =
        RecordBridgeEraseBarrier(bootIdentity, nowElapsedMs, Math.addExact(nowElapsedMs, COOLDOWN_MS))

    /**
     * A reboot resets elapsedRealtime. If boot identity cannot be established, only a new
     * barrier created in the current process is trusted. Never compare a prior boot's
     * elapsed time or use wall-clock time to authorize erasure.
     */
    fun reconcile(
        previous: RecordBridgeEraseBarrier?,
        nowElapsedMs: Long,
        bootIdentity: Int?,
        unknownBootEstablishedInProcess: Boolean,
    ): RecordBridgeEraseBarrier? {
        if (previous == null) return null
        val sameBoot = if (bootIdentity != null) previous.bootIdentity == bootIdentity
            else previous.bootIdentity == null && unknownBootEstablishedInProcess
        return if (sameBoot && nowElapsedMs >= previous.sinceElapsedMs) previous
            else afterPoll(nowElapsedMs, bootIdentity)
    }

    fun mayErase(nowElapsedMs: Long, barrier: RecordBridgeEraseBarrier?, receiverActive: Boolean): Boolean =
        !receiverActive && (barrier == null || nowElapsedMs >= barrier.notBeforeElapsedMs)
}

/** Local authorization complements the provider's paired-owner authentication. */
fun <T> checkRecordBridgeAuthorization(
    envelope: RecordBridgeEnvelope,
    authenticatedDeviceId: String?,
    locallyEnabledContexts: Set<ContextKey>,
    clock: Clock,
): RecordBridgeReport<T>? {
    if (authenticatedDeviceId == null || authenticatedDeviceId != envelope.deviceId)
        return RecordBridgeReport.Failed(RecordBridgeCode.UNAUTHORIZED)
    if (envelope.context !in locallyEnabledContexts)
        return RecordBridgeReport.Failed(RecordBridgeCode.UNSUPPORTED_SCOPE)
    if (envelope.version != RECORD_BRIDGE_VERSION)
        return RecordBridgeReport.Failed(RecordBridgeCode.INVALID_COMMAND)
    val now = clock.instant()
    if (!envelope.expiresAt.isAfter(now)) return RecordBridgeReport.Expired()
    if (envelope.expiresAt.isAfter(now.plusSeconds(MAX_FUTURE_EXPIRY_SECONDS)))
        return RecordBridgeReport.Failed(RecordBridgeCode.INVALID_COMMAND)
    return null
}

/**
 * A code-owned typed handler for one context, never a generic database interface.
 * The repository commits record + idempotency receipt before returning Committed.
 * Source, precision, links and value constraints are validated by the context codec.
 */
class RecordBridgeExecutor<T>(
    private val context: ContextKey,
    private val repository: RecordRepository<T>,
    private val clock: Clock,
) {
    fun execute(
        envelope: RecordBridgeEnvelope,
        operation: RecordBridgeOperation<T>,
        authenticatedDeviceId: String?,
        locallyEnabledContexts: Set<ContextKey>,
    ): RecordBridgeReport<T> {
        checkRecordBridgeAuthorization<T>(envelope, authenticatedDeviceId, locallyEnabledContexts, clock)
            ?.let { return it }
        if (envelope.context != context) return RecordBridgeReport.Failed(RecordBridgeCode.UNSUPPORTED_SCOPE)
        return try {
            when (operation) {
                is RecordBridgeOperation.Create -> mutation(repository.create(envelope.commandId, operation.id, operation.draft))
                is RecordBridgeOperation.Update -> {
                    if (operation.revision !in 1L until MAX_WIRE_REVISION)
                        RecordBridgeReport.Failed(RecordBridgeCode.INVALID_COMMAND)
                    else mutation(repository.update(envelope.commandId, operation.id, operation.revision, operation.draft))
                }
                is RecordBridgeOperation.Delete -> {
                    if (operation.revision !in 1L until MAX_WIRE_REVISION)
                        RecordBridgeReport.Failed(RecordBridgeCode.INVALID_COMMAND)
                    else mutation(repository.delete(envelope.commandId, operation.id, operation.revision))
                }
                is RecordBridgeOperation.Get -> repository.get(operation.id)?.let { RecordBridgeReport.Found(it) }
                    ?: RecordBridgeReport.Failed(RecordBridgeCode.NOT_FOUND)
                is RecordBridgeOperation.ListRecords -> datePage(operation)
            }
        } catch (_: RecordStoreException) {
            // No filesystem paths, payloads or exception details cross the bridge.
            RecordBridgeReport.Failed(RecordBridgeCode.STORE_UNAVAILABLE)
        }
    }

    private fun mutation(result: MutationResult): RecordBridgeReport<T> = when (result) {
        is MutationResult.Committed -> RecordBridgeReport.Committed(result.id, result.revision, result.replayed)
        is MutationResult.RevisionConflict -> RecordBridgeReport.Conflict(result.currentRevision)
        MutationResult.IdAlreadyExists -> RecordBridgeReport.Failed(RecordBridgeCode.ID_ALREADY_EXISTS)
        MutationResult.DuplicateSource -> RecordBridgeReport.Failed(RecordBridgeCode.DUPLICATE_SOURCE)
        MutationResult.NotFound -> RecordBridgeReport.Failed(RecordBridgeCode.NOT_FOUND)
        MutationResult.CommandConflict -> RecordBridgeReport.Failed(RecordBridgeCode.COMMAND_CONFLICT)
        MutationResult.InvalidPayload -> RecordBridgeReport.Failed(RecordBridgeCode.INVALID_PAYLOAD)
        MutationResult.CapacityReached -> RecordBridgeReport.Failed(RecordBridgeCode.CAPACITY)
    }

    private fun datePage(query: RecordBridgeOperation.ListRecords<T>): RecordBridgeReport<T> {
        val matching = mutableListOf<StoredRecord<T>>()
        var cursor = query.after
        // Bounded scans through ID pages. Date filtering never skips matching rows behind a cursor.
        repeat(100) {
            val page = repository.page(cursor, 200)
            for (record in page.records) {
                val observed = record.draft.observedAt.instant
                if ((query.from == null || observed >= query.from) &&
                    (query.to == null || observed < query.to)) {
                    matching.add(record)
                    if (matching.size > query.limit) {
                        val selected = matching.take(query.limit)
                        return RecordBridgeReport.Page(selected, selected.last().id)
                    }
                }
            }
            val next = page.nextAfter ?: return RecordBridgeReport.Page(matching.toList(), null)
            val previous = cursor
            if (previous != null && next.value <= previous.value)
                return RecordBridgeReport.Failed(RecordBridgeCode.STORE_UNAVAILABLE)
            cursor = next
        }
        return RecordBridgeReport.Failed(RecordBridgeCode.CAPACITY)
    }
}
