package dev.phoneagent.data.personal

import dev.phoneagent.domain.DeviceCredentials
import dev.phoneagent.domain.personal.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import javax.crypto.spec.SecretKeySpec

/** Synthetic provider transport and real encrypted file repository; no network or device operations. */
class DiagnosticRecordBridgeTest {
    @get:Rule val temp = TemporaryFolder()
    private val now = Instant.parse("2027-01-02T12:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val key = SecretKeySpec(ByteArray(32) { 19 }, "AES")
    private val paired = DeviceCredentials("synthetic_device_id", "synthetic_device_token", "synthetic_site_token")
    private fun repo() = PersonalRecordStore(temp.root.toPath(), diagnosticFixtureContext,
        DiagnosticFixtureCodec, key, clock)
    private fun wire() = DiagnosticRecordBridge(::repo, clock)

    private fun draft(counter: Int, observed: String = "2027-01-02T12:00:00Z", sourceId: String? = null) =
        JSONObject().put("value", JSONObject().put("counter", counter))
            .put("observed_at", JSONObject().put("instant", observed).put("zone", "UTC"))
            .put("source", JSONObject().put("kind", "BRIDGE").apply { sourceId?.let { put("external_id", it) } })
            .put("precision", "EXACT").put("links", JSONArray())
    private fun command(commandId: String, op: String, args: JSONObject) = JSONObject()
        .put("version", 1).put("id", commandId).put("device_id", paired.deviceId)
        .put("context", "diagnostic_fixture").put("operation", op)
        .put("expires_at", now.plusSeconds(120).toEpochMilli()).put("args", args)
    private fun create(commandId: String, recordId: String, body: JSONObject = draft(1)) =
        command(commandId, "create", JSONObject().put("id", recordId).put("draft", body))
    private fun report(command: JSONObject) = wire().resultBody(command, paired.deviceId)!!.getJSONObject("report")
    private fun status(command: JSONObject) = report(command).getString("status")

    @Test fun lostAckRedeliveryCommitsOnceAndReadsUpdatesDeletesByStableId() {
        val cmd = create("command_create", "record_a")
        var failPoll = true
        var loseAck = true
        var lastReport: JSONObject? = null
        var sent = 0
        fun mockTransport(credentials: DeviceCredentials, body: JSONObject): JSONObject {
            assertEquals(paired, credentials)
            return when (body.getString("action")) {
                "records_poll" -> {
                    assertEquals(1, body.getInt("version"))
                    val capabilities = body.getJSONArray("contexts").getJSONObject(0)
                    assertEquals("diagnostic_fixture", capabilities.getString("context"))
                    if (failPoll) { failPoll = false; throw IOException("offline") }
                    JSONObject().put("ok", true).put("command", cmd)
                }
                "records_result" -> {
                    sent++
                    val committed = repo().get(RecordId("record_a"))!!
                    assertEquals(1L, committed.revision) // durable before result transmission
                    lastReport = body.getJSONObject("report")
                    assertEquals("command_create", body.getString("id"))
                    if (loseAck) { loseAck = false; throw IOException("lost ACK") }
                    JSONObject().put("ok", true)
                }
                else -> error("Unexpected action")
            }
        }
        assertThrows(IOException::class.java) { DiagnosticRecordBridgePoller(wire(), ::mockTransport).pollOnce(paired) { true } }
        assertTrue(repo().page().records.isEmpty())
        assertThrows(IOException::class.java) { DiagnosticRecordBridgePoller(wire(), ::mockTransport).pollOnce(paired) { true } }
        assertFalse(lastReport!!.getBoolean("replayed"))
        // A newly opened encrypted repo and fresh poller replay the same command safely.
        assertEquals(RecordBridgePollOutcome.ACKNOWLEDGED,
            DiagnosticRecordBridgePoller(wire(), ::mockTransport).pollOnce(paired) { true })
        assertEquals(2, sent)
        assertTrue(lastReport!!.getBoolean("replayed"))
        assertEquals(1, repo().page().records.size)
        assertEquals("command_conflict", report(create("command_create", "record_a", draft(9))).getString("code"))
        val get = command("read_1", "get", JSONObject().put("id", "record_a"))
        assertEquals(1, report(get).getJSONObject("record").getJSONObject("draft").getJSONObject("value").getInt("counter"))
        val update = command("update_1", "update", JSONObject().put("id", "record_a")
            .put("expected_revision", 1).put("draft", draft(2)))
        assertEquals(2L, report(update).getLong("revision"))
        val stale = command("stale_update", "update", JSONObject().put("id", "record_a")
            .put("expected_revision", 1).put("draft", draft(3)))
        val conflict = report(stale)
        assertEquals("conflict", conflict.getString("status"))
        assertEquals("revision_conflict", conflict.getString("code"))
        assertEquals(2L, conflict.getLong("revision"))
        val delete = command("delete_1", "delete", JSONObject().put("id", "record_a").put("expected_revision", 2))
        assertEquals("committed", status(delete))
        assertTrue(report(delete).getBoolean("replayed"))
        assertEquals("not_found", report(get).getString("code"))
        assertTrue(repo().page().records.isEmpty())
    }

    @Test fun wrongOwnerContextExpiryAndMalformedPayloadNeverMutate() {
        val fixture = create("c1", "record_a")
        assertEquals("unauthorized", report(JSONObject(fixture.toString()).put("device_id", "other")).getString("code"))
        assertEquals("unsupported_scope", report(JSONObject(fixture.toString()).put("context", "finance")).getString("code"))
        assertEquals("expired", status(JSONObject(fixture.toString()).put("expires_at", now.toEpochMilli())))
        assertEquals("invalid_command", report(JSONObject(fixture.toString()).put("expires_at",
            now.plusSeconds(301).toEpochMilli())).getString("code"))
        assertEquals("invalid_command", report(JSONObject(fixture.toString()).put("version", 2)).getString("code"))
        assertEquals("invalid_command", report(create("c2", "record_a", draft(1000))).getString("code"))
        val forgedSource = draft(1).put("source", JSONObject().put("kind", "OWNER"))
        assertEquals("invalid_command", report(create("c3", "record_a", forgedSource)).getString("code"))
        val badZone = draft(1).put("observed_at", JSONObject().put("instant", now.toString()).put("zone", "Europe/Kiev"))
        assertEquals("invalid_command", report(create("c_bad_zone", "record_a", badZone)).getString("code"))
        val malformed = draft(1).put("value", JSONObject().put("counter", "1"))
        assertEquals("invalid_command", report(create("c4", "record_a", malformed)).getString("code"))
        val links = draft(1).put("links", JSONArray().put(JSONObject().put("context", "finance").put("id", "anything")))
        assertEquals("invalid_command", report(create("c5", "record_a", links)).getString("code"))
        val arbitrary = command("c6", "sql", JSONObject().put("query", "SELECT 1"))
        assertEquals("invalid_command", report(arbitrary).getString("code"))
        assertNull(wire().resultBody(JSONObject(fixture.toString()).put("id", "bad id"), paired.deviceId))
        assertTrue(repo().page().records.isEmpty())
        // Revoked local opt-in after a poll response must not execute or acknowledge it.
        var enabled = true
        val revoked = DiagnosticRecordBridgePoller(wire()) { _, body ->
            assertEquals("records_poll", body.getString("action"))
            enabled = false
            JSONObject().put("ok", true).put("command", fixture)
        }
        assertEquals(RecordBridgePollOutcome.STOPPED, revoked.pollOnce(paired) { enabled })
        assertTrue(repo().page().records.isEmpty())
    }

    @Test fun paginationFiltersInclusiveFromExclusiveToWithoutSkippingRows() {
        val times = listOf("2027-01-01T12:00:00Z", "2027-01-02T00:00:00Z",
            "2027-01-02T12:00:00Z", "2027-01-03T00:00:00Z")
        for ((index, time) in times.withIndex()) {
            assertEquals("committed", status(create("create_$index", "record_$index", draft(index + 1, time))))
        }
        val args = JSONObject().put("limit", 1).put("from", "2027-01-02T00:00:00Z")
            .put("to", "2027-01-03T00:00:00Z")
        val first = report(command("list_first", "list", args))
        assertEquals("record_1", first.getJSONArray("records").getJSONObject(0).getString("id"))
        assertEquals("record_1", first.getString("next_after"))
        val second = report(command("list_second", "list", JSONObject(args.toString()).put("after", first.getString("next_after"))))
        assertEquals("record_2", second.getJSONArray("records").getJSONObject(0).getString("id"))
        assertTrue(second.isNull("next_after"))
        assertEquals("invalid_command", report(command("bad_page", "list", JSONObject().put("limit", 21))).getString("code"))
        assertEquals("invalid_command", report(command("bad_range", "list", JSONObject()
            .put("from", "2027-01-03T00:00:00Z").put("to", "2027-01-02T00:00:00Z"))).getString("code"))
        assertEquals("committed", status(create("dedupe_first", "source_a", draft(5, sourceId = "source_1"))))
        assertEquals("duplicate_source", report(create("dedupe_next", "source_b", draft(5, sourceId = "source_1"))).getString("code"))
    }

    @Test fun oldProviderDoesNotDispatchExistingHomeOrCallCommands() {
        val poller = DiagnosticRecordBridgePoller(wire()) { _, body ->
            assertEquals("records_poll", body.getString("action"))
            JSONObject().put("ok", false)
        }
        assertEquals(RecordBridgePollOutcome.UNAVAILABLE, poller.pollOnce(paired) { true })
        assertTrue(repo().page().records.isEmpty())
    }
}
