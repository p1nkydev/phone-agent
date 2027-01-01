package dev.phoneagent.lab

import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class BillStatusTest {
    private val jan = YearMonth.of(2027,1)
    private val saved = mapOf("0.2027-01.fee" to "12", "0.2027-01.paid" to "12.00",
        "1.2027-01.fee" to "4", "2.2027-01.fee" to "0")

    @Test fun onlyLastPaymentCelebrates() {
        assertTrue(monthlyBills(saved,3,jan).settledAfter(1))
        assertFalse(monthlyBills(saved,3,jan).settledAfter(0))
        assertFalse(monthlyBills(saved,4,jan).settledAfter(1))
        assertFalse(monthlyBills(saved - "0.2027-01.paid",3,jan).settledAfter(1))
    }

    @Test fun carryFeeButNeverPayment() {
        val next = monthlyBills(saved,1,jan.plusMonths(1)).single()
        assertFalse(next.paid)
        assertEquals("12.00",next.amount?.toPlainString())
        assertFalse(monthlyBills(saved + ("0.2027-01.fee" to "9"),1,jan).single().paid)
    }

    @Test fun archiveKeepsEarlierMonthsAndOtherIds() {
        val data = saved + mapOf("0.end" to "2027-02","1.start" to "2027-02")
        assertTrue(monthlyBills(data,2,jan).single().paid)
        assertEquals(1,monthlyBills(data,2,jan.plusMonths(1)).single().id)
    }
}
