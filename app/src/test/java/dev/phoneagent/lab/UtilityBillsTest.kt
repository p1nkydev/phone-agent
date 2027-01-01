package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class UtilityBillsTest {
    @Test fun costs() {
        assertEquals("9.15", billAmount("10","12,5","3.258","1")?.toPlainString())
        assertEquals("71.00", billAmount("","","","71")?.toPlainString())
        assertNull(billAmount("5","4","1",""))
        assertNull(billAmount("5","","1",""))
        assertNull(billAmount("","","","-10"))
    }

    @Test fun link() {
        val iban = "UA843000010000000047330992708"
        fun build(account:String, purpose:String) =
            paymentLink("Тест",account,"00032106",purpose,"42.10".toBigDecimal())
        assertNull(build(iban.dropLast(1)+"9","Газ"))
        assertNull(build(iban,"Газ\nінше"))
        val link = requireNotNull(build(iban,"Газ"))
        val data = String(Base64.getUrlDecoder().decode(link.removePrefix("https://bank.gov.ua/qr/")))
        assertEquals("BCD\n002\n1\nUCT\n\nТест\n$iban\nUAH42.10\n00032106\n\n\nГаз\n",data)
    }
}