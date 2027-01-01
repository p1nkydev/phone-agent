package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class UtilityBillsTest {
    @Test fun costs() {
        assertEquals("9.15", billAmount("10","12,5","3.258","1")?.toPlainString())
        assertEquals("71.00", billAmount("","","","71")?.toPlainString())
        assertNull(billAmount("5","4","1",""))
        assertNull(billAmount("5","","1",""))
        assertNull(billAmount("","","","-10"))
    }

    @Test fun missingOrInvalidInput() {
        assertNull(billAmount("","","",""))
        assertNull(billAmount("0","1","1e3",""))
        assertNull(billAmount("0","1","-1",""))
        assertEquals("0.00", billAmount("7","7","4.32","")?.toPlainString())
        assertEquals("432.00", billAmount("105","205","4.32","")?.toPlainString())
    }
}
