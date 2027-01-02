package dev.phoneagent.data.personal

/**
 * A context-owned typed encoding. Each feature owns validation and schema migrations.
 * Decode every historical payload version that the feature supports or throw on unknown versions.
 * Encoded payloads and canonical identity bytes are bounded by the store (1 MiB).
 */
interface RecordCodec<T> {
    val version: Int
    fun encode(value: T): ByteArray
    fun decode(version: Int, payload: ByteArray): T

    /**
     * Deterministic canonical logical value encoding, stable across storage schema versions.
     * Used exclusively for durable command idempotency; do not include volatile timestamps.
     * Return a fresh byte array, as the store wipes temporary bytes.
     */
    fun canonicalIdentity(value: T): ByteArray
}
