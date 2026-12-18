package dev.phoneagent.domain

import org.junit.Assert.*
import org.junit.Test

class CallOpeningTest {
    @Test fun modeIsExplicit() {
        assertEquals(CallOpening(OpeningMode.AUTO, "Call a friend"), CallOpening.parse("Call a friend"))
        assertEquals(CallOpening(OpeningMode.DIRECT, "Say hello"), CallOpening.parse("  [DIRECT] Say hello "))
        assertEquals(CallOpening(OpeningMode.IVR, "Book an appointment"), CallOpening.parse("[IVR] Book an appointment"))
        assertEquals(CallOpening(OpeningMode.AUTO, "Use [IVR] if needed"), CallOpening.parse("Use [IVR] if needed"))
        assertEquals(CallOpening(OpeningMode.DIRECT, ""), CallOpening.parse("[DIRECT] "))
    }
    @Test fun openingIsFasterButConversationAndTransferKeepLongerPauses() {
        assertEquals(500, OpeningTiming.FIRST_SILENCE_MS)
        assertEquals(1800, OpeningTiming.NORMAL_SILENCE_MS)
        assertEquals(0L, OpeningTiming.silentWaitMs(OpeningMode.DIRECT, 0))
        assertEquals(1500L, OpeningTiming.silentWaitMs(OpeningMode.AUTO, 0))
        assertEquals(3200L, OpeningTiming.silentWaitMs(OpeningMode.IVR, 0))
        assertEquals(12000L, OpeningTiming.silentWaitMs(OpeningMode.AUTO, 1))
    }
}
