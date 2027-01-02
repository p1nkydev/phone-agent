package dev.phoneagent.domain.personal

import java.time.Instant
import java.time.ZoneId
import java.util.Currency
import java.util.UUID

private val opaqueId = Regex("[A-Za-z0-9_-]{1,128}")
private val contextName = Regex("[a-z][a-z0-9_]{0,47}")

@JvmInline
value class RecordId(val value: String) {
    init { require(opaqueId.matches(value)) { "Invalid record ID" } }
    override fun toString() = "RecordId(redacted)"
    companion object { fun random() = RecordId(UUID.randomUUID().toString()) }
}

@JvmInline
value class CommandId(val value: String) {
    init { require(opaqueId.matches(value)) { "Invalid command ID" } }
    override fun toString() = "CommandId(redacted)"
    companion object { fun random() = CommandId(UUID.randomUUID().toString()) }
}

/** A code-owned bounded context; never derived from user-entered text. */
@JvmInline
value class ContextKey(val value: String) {
    init { require(contextName.matches(value)) { "Invalid context key" } }
}

/** Opaque source event ID (or its stable fingerprint), never a receipt, VIN, or raw text. */
@JvmInline
value class ExternalSourceId(val value: String) {
    init { require(opaqueId.matches(value)) { "Invalid source ID" } }
    override fun toString() = "ExternalSourceId(redacted)"
}

enum class RecordSourceKind { OWNER, BRIDGE, IMPORT, DEVICE, DERIVED }

data class RecordSource(
    val kind: RecordSourceKind,
    val externalId: ExternalSourceId? = null,
) {
    override fun toString() = "RecordSource(kind=$kind)"
}

enum class RecordPrecision { EXACT, ESTIMATED, UNKNOWN }

/** UTC instant and the owner's original time zone, independent of the current device zone. */
data class RecordTime(val instant: Instant, val zone: ZoneId) {
    override fun toString() = "RecordTime(redacted)"
}

data class RecordReference(val context: ContextKey, val id: RecordId)

/** Signed amount in ISO 4217 minor units; no implicit formatting, FX, or floating point. */
data class Money(val minorUnits: Long, val currencyCode: String) {
    init {
        require(currencyCode.matches(Regex("[A-Z]{3}"))) { "Expected ISO currency code" }
        require(Currency.getInstance(currencyCode).defaultFractionDigits >= 0) { "Unsupported currency" }
    }

    val fractionDigits: Int get() = Currency.getInstance(currencyCode).defaultFractionDigits

    operator fun plus(other: Money): Money {
        require(currencyCode == other.currencyCode) { "Currency mismatch" }
        return Money(Math.addExact(minorUnits, other.minorUnits), currencyCode)
    }

    override fun toString() = "Money(redacted)"
}

/**
 * Context-specific typed value plus shared provenance. Revisions and write timestamps are
 * assigned by the repository, not by a client or imported payload.
 */
data class RecordDraft<T>(
    val value: T,
    val observedAt: RecordTime,
    val source: RecordSource,
    val precision: RecordPrecision,
    val links: Set<RecordReference> = emptySet(),
) {
    init { require(links.size <= 64) { "Too many record links" } }
    override fun toString() = "RecordDraft(redacted)"
}

data class StoredRecord<T>(
    val id: RecordId,
    val revision: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
    val draft: RecordDraft<T>,
) {
    init {
        require(revision > 0) { "Invalid revision" }
        require(updatedAt >= createdAt) { "Invalid write timestamps" }
    }
    override fun toString() = "StoredRecord(revision=$revision)"
}

data class RecordPage<T>(val records: List<StoredRecord<T>>, val nextAfter: RecordId?) {
    override fun toString() = "RecordPage(count=${records.size})"
}

sealed interface MutationResult {
    /** Durable only after the data layer commits the record and receipt together. */
    data class Committed(val id: RecordId, val revision: Long, val replayed: Boolean) : MutationResult
    data class RevisionConflict(val currentRevision: Long) : MutationResult
    data object IdAlreadyExists : MutationResult
    data object DuplicateSource : MutationResult
    data object NotFound : MutationResult
    data object CommandConflict : MutationResult
    data object InvalidPayload : MutationResult
    data object CapacityReached : MutationResult
}

enum class RecordStoreFailure { UNAVAILABLE, CORRUPT, UNSUPPORTED_SCHEMA, CAPACITY }

/** No paths, record IDs, values, or underlying exception text in this exception. */
class RecordStoreException(val failure: RecordStoreFailure) : IllegalStateException("Personal store: $failure")

/**
 * All I/O methods are synchronous: invoke on an IO dispatcher, never on Compose's UI thread.
 * One context owns its own repository, schema and codec. Cross-context links are non-owning
 * references, not automatic cascades. No transport, analytics, or cloud behavior here.
 */
interface RecordRepository<T> {
    fun create(commandId: CommandId, id: RecordId, draft: RecordDraft<T>): MutationResult
    fun update(commandId: CommandId, id: RecordId, expectedRevision: Long, draft: RecordDraft<T>): MutationResult
    fun delete(commandId: CommandId, id: RecordId, expectedRevision: Long): MutationResult
    fun get(id: RecordId): StoredRecord<T>?

    /** Exact source lookup only when an opaque external ID is available. */
    fun getBySource(source: RecordSource): StoredRecord<T>?

    /** Exclusive stable-ID cursor; ordered by ID, bounded to 1..200. Not a multi-page snapshot. */
    fun page(after: RecordId? = null, limit: Int = 50): RecordPage<T>

    /** Re-encode older payload versions atomically, preserving IDs and record metadata. */
    fun migrate(): Int

    /** Explicit local owner action only. Clears this context, including idempotency receipts. */
    fun erase()
}
