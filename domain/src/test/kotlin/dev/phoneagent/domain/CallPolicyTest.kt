package dev.phoneagent.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallPolicyTest {
    @Test fun allowsOnlyOrdinaryDomesticE164() {
        assertTrue(CallPolicy.allowed("+380501234567"))
        assertTrue(CallPolicy.allowed("+380342123456"))
        listOf("112", "+380112", "0501234567", "+380800123456", "+380900123456",
            "+380701234567", "+16505551234", "+380501234567#",
            "+380501234567,1234", " +380501234567").forEach {
            assertFalse(it, CallPolicy.allowed(it))
        }
    }
    @Test fun resamplingIsThreeToOneAndPreservesSignedConstantSamples() {
        val samples = byteArrayOf(0x00, 0x00, 0x7f, 0x7f, 0x00, 0x80.toByte(), 0xff.toByte(), 0xff.toByte())
        val up = PcmResample.to24k(samples)
        assertTrue(up.size == samples.size * 3)
        assertArrayEquals(samples, PcmResample.to8k(up))
    }
}
