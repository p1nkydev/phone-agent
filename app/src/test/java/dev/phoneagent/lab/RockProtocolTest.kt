package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class RockProtocolTest {
    private val rooms=listOf(Zone(16,"Кабінет","123"),Zone(19,"Кухня","456"))

    @Test fun resolveNamedSegmentsOnly() {
        assertEquals(listOf(19,16),resolveRooms(listOf("Кухня","кабінет"),rooms))
        for (bad in listOf(emptyList(),listOf(""),listOf("Спальня"),listOf("Кухня","кухня"))) {
            assertThrows(RockIssue::class.java) { resolveRooms(bad,rooms) }
        }
        assertThrows(RockIssue::class.java) {
            resolveRooms(listOf("Кухня"),rooms+Zone(20,"Кухня","789"))
        }
    }

    @Test fun readReferenceFrameAndRejectDamage() {
        // python-roborock 7.41.0 create_mqtt_encoder, synthetic key and payload.
        val bytes="312e3000030d4100004e216553f1000066002008fa33b8753c8857df39f76140f9f8eee4988f4e35829a7985ccbddcb5f85cbd5a412091"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("""{"dps":{"102":"{}"}}""",RockFrame.decode(bytes,"sample-key-12345"))
        bytes[21]=0
        assertThrows(IllegalArgumentException::class.java) { RockFrame.decode(bytes,"sample-key-12345") }
    }

    @Test fun writeReferencePayload() {
        val frame=RockFrame.encode(1700000000,"sample-key-12345","""{"dps":{"102":"{}"}}""")
        assertEquals(101,frame[16].toInt())
        assertEquals("08fa33b8753c8857df39f76140f9f8eee4988f4e35829a7985ccbddcb5f85cbd",frame.copyOfRange(19,51).hex())
    }
}
