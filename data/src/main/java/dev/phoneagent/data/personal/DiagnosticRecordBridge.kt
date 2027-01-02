package dev.phoneagent.data.personal

import dev.phoneagent.domain.DeviceCredentials
import dev.phoneagent.domain.personal.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** Wire boundary for the single allow-listed synthetic context. Strict JSON, no generic data access. */
class DiagnosticRecordBridge(
    private val openRepository: () -> RecordRepository<DiagnosticFixtureValue>,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val scopes = setOf(diagnosticFixtureContext)

    fun pollBody(): JSONObject = JSONObject()
        .put("action", "records_poll").put("version", RECORD_BRIDGE_VERSION)
        .put("contexts", JSONArray().put(JSONObject().put("context", diagnosticFixtureContext.value)
            .put("operations", JSONArray(listOf("create", "get", "list", "update", "delete")))))

    /**
     * A well-formed command ID is mandatory for a reply. Invalid IDs cannot be
     * acknowledged, and are left to expire at the provider. All other parse failures
     * produce only a safe code, never input or parser exception text.
     */
    fun resultBody(command: JSONObject, authenticatedDeviceId: String): JSONObject? {
        val id = try { CommandId(command.string("id")) } catch (_: Exception) { return null }
        val report: RecordBridgeReport<DiagnosticFixtureValue> = try {
            command.fields(setOf("version", "id", "device_id", "context", "operation", "expires_at", "args"))
            val envelope = RecordBridgeEnvelope(id, command.string("device_id"),
                ContextKey(command.string("context")), Instant.ofEpochMilli(command.number("expires_at")),
                command.number("version").also { require(it in 1..Int.MAX_VALUE.toLong()) }.toInt())
            checkRecordBridgeAuthorization<DiagnosticFixtureValue>(envelope, authenticatedDeviceId, scopes, clock)
                ?: run {
                    val operation = decodeOperation(command.string("operation"), command.getJSONObject("args"))
                    RecordBridgeExecutor(diagnosticFixtureContext, openRepository(), clock).execute(
                        envelope, operation, authenticatedDeviceId, scopes,
                    )
                }
        } catch (_: RecordStoreException) {
            RecordBridgeReport.Failed(RecordBridgeCode.STORE_UNAVAILABLE)
        } catch (_: Exception) {
            RecordBridgeReport.Failed(RecordBridgeCode.INVALID_COMMAND)
        }
        return JSONObject().put("action", "records_result").put("version", RECORD_BRIDGE_VERSION)
            .put("id", id.value).put("report", encodeReport(report))
    }

    private fun decodeOperation(name: String, args: JSONObject): RecordBridgeOperation<DiagnosticFixtureValue> =
        when (name) {
            "create" -> {
                args.fields(setOf("id", "draft"))
                RecordBridgeOperation.Create(RecordId(args.string("id")), decodeDraft(args.getJSONObject("draft")))
            }
            "get" -> {
                args.fields(setOf("id"))
                RecordBridgeOperation.Get(RecordId(args.string("id")))
            }
            "update" -> {
                args.fields(setOf("id", "expected_revision", "draft"))
                RecordBridgeOperation.Update(RecordId(args.string("id")), args.revision(),
                    decodeDraft(args.getJSONObject("draft")))
            }
            "delete" -> {
                args.fields(setOf("id", "expected_revision"))
                RecordBridgeOperation.Delete(RecordId(args.string("id")), args.revision())
            }
            "list" -> {
                args.fields(emptySet(), setOf("after", "limit", "from", "to"))
                RecordBridgeOperation.ListRecords(
                    after = args.optionalString("after")?.let(::RecordId),
                    limit = if (args.has("limit")) args.number("limit").also { require(it in 1..20) }.toInt() else 10,
                    from = args.optionalString("from")?.let(::utcInstant),
                    to = args.optionalString("to")?.let(::utcInstant),
                )
            }
            else -> throw IllegalArgumentException("Unsupported operation")
        }

    private fun decodeDraft(value: JSONObject): RecordDraft<DiagnosticFixtureValue> {
        value.fields(setOf("value", "observed_at", "source", "precision", "links"))
        val data = value.getJSONObject("value").apply { fields(setOf("counter")) }
        val observed = value.getJSONObject("observed_at").apply { fields(setOf("instant", "zone")) }
        val source = value.getJSONObject("source").apply { fields(setOf("kind"), setOf("external_id")) }
        require(source.string("kind") == RecordSourceKind.BRIDGE.name)
        require(value.getJSONArray("links").length() == 0)
        val zone = observed.string("zone").also { require(it == "UTC" || it in ZoneId.getAvailableZoneIds()) }
        return RecordDraft(
            DiagnosticFixtureValue(data.number("counter").also { require(it in 1..999) }.toInt()),
            RecordTime(utcInstant(observed.string("instant")), ZoneId.of(zone)),
            RecordSource(RecordSourceKind.BRIDGE, source.optionalString("external_id")?.let(::ExternalSourceId)),
            RecordPrecision.valueOf(value.string("precision")),
        )
    }

    private fun encodeReport(report: RecordBridgeReport<DiagnosticFixtureValue>): JSONObject = when (report) {
        is RecordBridgeReport.Committed -> JSONObject().put("status", "committed")
            .put("id", report.id.value).put("revision", report.revision).put("replayed", report.replayed)
        is RecordBridgeReport.Found -> JSONObject().put("status", "ok").put("record", encodeRecord(report.record))
        is RecordBridgeReport.Page -> JSONObject().put("status", "ok")
            .put("records", JSONArray(report.records.map(::encodeRecord)))
            .put("next_after", report.nextAfter?.value ?: JSONObject.NULL)
        is RecordBridgeReport.Conflict -> JSONObject().put("status", "conflict")
            .put("code", RecordBridgeCode.REVISION_CONFLICT.wire).put("revision", report.revision)
        is RecordBridgeReport.Failed -> JSONObject().put("status", "failed").put("code", report.code.wire)
        is RecordBridgeReport.Expired -> JSONObject().put("status", "expired")
    }

    private fun encodeRecord(record: StoredRecord<DiagnosticFixtureValue>): JSONObject = JSONObject()
        .put("id", record.id.value).put("revision", record.revision)
        .put("created_at", record.createdAt.toString()).put("updated_at", record.updatedAt.toString())
        .put("draft", JSONObject()
            .put("value", JSONObject().put("counter", record.draft.value.counter))
            .put("observed_at", JSONObject().put("instant", record.draft.observedAt.instant.toString())
                .put("zone", record.draft.observedAt.zone.id))
            .put("source", JSONObject().put("kind", record.draft.source.kind.name).apply {
                record.draft.source.externalId?.let { put("external_id", it.value) }
            })
            .put("precision", record.draft.precision.name)
            .put("links", JSONArray()))

    private fun JSONObject.fields(required: Set<String>, optional: Set<String> = emptySet()) {
        val actual = keys().asSequence().toSet()
        require(actual.containsAll(required) && actual.all { it in required || it in optional })
    }
    private fun JSONObject.string(name: String): String = get(name) as? String ?: error("Invalid string")
    private fun JSONObject.optionalString(name: String): String? =
        if (!has(name) || isNull(name)) null else string(name)
    private fun JSONObject.number(name: String): Long = when (val value = get(name)) {
        is Int -> value.toLong()
        is Long -> value
        else -> error("Invalid integer")
    }
    private fun JSONObject.revision(): Long = number("expected_revision").also { require(it in 1..MAX_WIRE_REVISION) }
    private fun utcInstant(value: String): Instant {
        require(value.endsWith("Z"))
        return Instant.parse(value)
    }
}

/** Transport boundary: a lost result reply retries only via provider redelivery of the same ID. */
enum class RecordBridgePollOutcome { IDLE, ACKNOWLEDGED, STOPPED, UNAVAILABLE, UNCONFIRMED }

class DiagnosticRecordBridgePoller(
    private val wire: DiagnosticRecordBridge,
    private val request: (DeviceCredentials, JSONObject) -> JSONObject,
) {
    /**
     * Only call this from an explicit locally enabled receiver, off the main thread.
     * Recheck the current pairing/opt-in both before any mutation and before uploading.
     */
    fun pollOnce(
        credentials: DeviceCredentials,
        stillAuthorized: () -> Boolean,
    ): RecordBridgePollOutcome {
        if (!stillAuthorized()) return RecordBridgePollOutcome.STOPPED
        val response = request(credentials, wire.pollBody())
        if (!stillAuthorized()) return RecordBridgePollOutcome.STOPPED
        if (response.opt("ok") != true || !response.has("command"))
            return RecordBridgePollOutcome.UNAVAILABLE
        if (response.isNull("command")) return RecordBridgePollOutcome.IDLE
        val command = response.optJSONObject("command") ?: return RecordBridgePollOutcome.UNCONFIRMED
        val result = wire.resultBody(command, credentials.deviceId) ?: return RecordBridgePollOutcome.UNCONFIRMED
        if (!stillAuthorized()) return RecordBridgePollOutcome.STOPPED
        val ack = request(credentials, result)
        return if (ack.opt("ok") == true) RecordBridgePollOutcome.ACKNOWLEDGED
            else RecordBridgePollOutcome.UNCONFIRMED
    }
}
