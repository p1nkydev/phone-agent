package dev.phoneagent.domain.personal

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class RecordContractsTest {
    @Test fun moneyUsesExactMinorUnitsAndExplicitCurrency() {
        assertEquals(Money(125, "UAH"), Money(100, "UAH") + Money(25, "UAH"))
        assertEquals(2, Money(1, "UAH").fractionDigits)
        assertEquals(0, Money(1, "JPY").fractionDigits)
        assertEquals(3, Money(1, "KWD").fractionDigits)
        assertThrows(IllegalArgumentException::class.java) { Money(10, "uah") }
        assertThrows(IllegalArgumentException::class.java) { Money(10, "XXX") }
        assertThrows(IllegalArgumentException::class.java) { Money(10, "ZZZ") }
        assertThrows(IllegalArgumentException::class.java) { Money(10, "UAH") + Money(10, "USD") }
        assertThrows(ArithmeticException::class.java) { Money(Long.MAX_VALUE, "UAH") + Money(1, "UAH") }
        assertFalse(Money(1234567, "UAH").toString().contains("1234567"))
    }

    @Test fun instantAndZoneDisambiguateDaylightSavingTime() {
        val zone = ZoneId.of("Europe/Kyiv")
        val before = RecordTime(Instant.parse("2026-10-25T00:30:00Z"), zone)
        val after = RecordTime(Instant.parse("2026-10-25T01:30:00Z"), zone)
        assertNotEquals(before.instant, after.instant)
        assertEquals(zone, before.zone)
        assertNotEquals(before, after)
        assertThrows(java.time.DateTimeException::class.java) { ZoneId.of("not/a/zone") }
    }

    @Test fun invalidIdentifiersAndMetadataAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ContextKey("../bad") }
        assertThrows(IllegalArgumentException::class.java) { RecordId("bad/id") }
        assertThrows(IllegalArgumentException::class.java) { CommandId("") }
        assertThrows(IllegalArgumentException::class.java) { ExternalSourceId("raw text") }
        assertNotEquals(RecordId.random(), RecordId.random())
        val draft = RecordDraft("synthetic", RecordTime(Instant.EPOCH, ZoneId.of("UTC")),
            RecordSource(RecordSourceKind.OWNER), RecordPrecision.EXACT)
        assertThrows(IllegalArgumentException::class.java) {
            StoredRecord(RecordId("fixture"), 0, Instant.EPOCH, Instant.EPOCH, draft)
        }
        assertThrows(IllegalArgumentException::class.java) {
            StoredRecord(RecordId("fixture"), 1, Instant.ofEpochSecond(1), Instant.EPOCH, draft)
        }
        assertThrows(IllegalArgumentException::class.java) {
            draft.copy(links = (1..65).map { RecordReference(ContextKey("demo"), RecordId("r$it")) }.toSet())
        }
        assertFalse(draft.toString().contains("synthetic"))
    }
}
