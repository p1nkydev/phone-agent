package dev.phoneagent.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelecomLiveParserTest {
    private val selected = TelecomLiveParser.SelectedSim("com.android.phone/com.android.services.telephony.TelephonyConnectionService", "4", "UserHandle{0}")
    private val account = "ComponentInfo{com.android.phone/com.android.services.telephony.TelephonyConnectionService}, 4, UserHandle{0}"

    private fun dump(vararg rows: String): Sequence<String> =
        (listOf("CallsManager:", "  mCalls:") + rows.map { "    $it" } + listOf("  mCallAudioManager:", "  historical data not read")).asSequence()

    private fun call(state: String, target: String = account, id: String = "TC@1") =
        "[Call id=$id, state=$state, tpac=$target, cmgr=null, handle=tel:**********, vidst=A, childs(0), has_parent(false), cap=[], prop=[]], voip=false"

    private fun one(row: String): TelecomLiveParser.LiveCall =
        (TelecomLiveParser.parse(dump(row), selected) as TelecomLiveParser.Result.Calls).calls.single()

    @Test fun emptyBlockRequiresTerminator() {
        val result = TelecomLiveParser.parse(dump(), selected) as TelecomLiveParser.Result.Calls
        assertTrue(result.calls.isEmpty())
        assertTrue(TelecomLiveParser.parse(sequenceOf("  mCalls:"), selected) is TelecomLiveParser.Result.Unavailable)
    }

    @Test fun matchesSelectedSimAndNormalizesStatePrefix() {
        val parsed = one(call("STATE_DIALING"))
        assertEquals("DIALING", parsed.state)
        assertEquals(TelecomLiveParser.Account.MATCH, parsed.account)
        assertTrue(parsed.isolated)
        assertFalse(parsed.voip)
    }

    @Test fun pendingDifferentAndRedactedSimNeverMatch() {
        assertEquals(TelecomLiveParser.Account.PENDING, one(call("CONNECTING", "null")).account)
        assertEquals(TelecomLiveParser.Account.OTHER, one(call("ACTIVE", account.replace(", 4,", ", 7,"))).account)
        assertEquals(TelecomLiveParser.Account.OTHER, one(call("ACTIVE", account.replace("UserHandle{0}", "UserHandle{10}"))).account)
        assertEquals(TelecomLiveParser.Account.UNKNOWN, one(call("ACTIVE", account.replace(", 4,", ", ***,"))).account)
    }

    @Test fun tolerantWhitespaceWrappersAndLegacyOptionalVoip() {
        val row = call("ACTIVE")
            .removePrefix("[")
            .replace("Call id=", "Call id = ")
            .replace("state=", "state = ")
            .replace("], voip=false", "]")
        assertEquals(TelecomLiveParser.Account.MATCH, one(row).account)
        val wrapped = TelecomLiveParser.parse(dump(
            "[Call id=TC@2, state = ACTIVE,",
            "  tpac=$account, cmgr=null,",
            "  handle=tel:****, vidst=A, children=0, hasParent=false, cap=[], prop=[]], voip=false"
        ), selected) as TelecomLiveParser.Result.Calls
        assertTrue(wrapped.calls.single().isolated)
        assertEquals(TelecomLiveParser.Account.MATCH, wrapped.calls.single().account)
    }

    @Test fun multipleOrConferenceOrIncomingRemainUnambiguousForRejection() {
        val result = TelecomLiveParser.parse(dump(call("DIALING"), call("RINGING", id = "TC@2")), selected) as TelecomLiveParser.Result.Calls
        assertEquals(2, result.calls.size)
        assertFalse(one(call("ACTIVE").replace("childs(0)", "childs(2)")).isolated)
        assertTrue(one(call("ACTIVE").replace("voip=false", "voip=true")).voip)
        assertTrue(one(call("ACTIVE").replace("voip=false", "voip=false, direction=INCOMING")).incoming)
    }

    @Test fun failureContainsShapeOnlyAndDoesNotScanHistory() {
        val secret = "private-handle-123"
        val malformed = TelecomLiveParser.parse(dump("unrecognized $secret"), selected) as TelecomLiveParser.Result.Unavailable
        assertFalse(malformed.shape.contains(secret))
        val read = sequence {
            yield("  mCalls:")
            yield("  mCallAudioManager:")
            error("Historical dump must not be inspected")
        }
        assertTrue(TelecomLiveParser.parse(read, selected) is TelecomLiveParser.Result.Calls)
        assertTrue(TelecomLiveParser.parse(sequenceOf("  mCalls:", "*** dump timeout"), selected) is TelecomLiveParser.Result.Unavailable)
    }
}
