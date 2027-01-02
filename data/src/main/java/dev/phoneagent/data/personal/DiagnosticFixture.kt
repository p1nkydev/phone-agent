package dev.phoneagent.data.personal

import dev.phoneagent.domain.personal.ContextKey
import java.nio.ByteBuffer

val diagnosticFixtureContext = ContextKey("diagnostic_fixture")

/** Synthetic test data only: no user payload, household or financial records. */
data class DiagnosticFixtureValue(val counter: Int) {
    init { require(counter in 1..999) }
}

object DiagnosticFixtureCodec : RecordCodec<DiagnosticFixtureValue> {
    override val version = 1
    override fun encode(value: DiagnosticFixtureValue): ByteArray =
        ByteBuffer.allocate(4).putInt(value.counter).array()
    override fun decode(version: Int, payload: ByteArray): DiagnosticFixtureValue {
        require(version == 1 && payload.size == 4)
        return DiagnosticFixtureValue(ByteBuffer.wrap(payload).int)
    }
    override fun canonicalIdentity(value: DiagnosticFixtureValue): ByteArray = encode(value)
}
