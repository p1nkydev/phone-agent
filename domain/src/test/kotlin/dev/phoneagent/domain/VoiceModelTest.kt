package dev.phoneagent.domain

import org.junit.Assert.*
import org.junit.Test

class VoiceModelTest {
    @Test fun allFourModelsRoundTrip() {
        assertEquals(4, VoiceModel.entries.size)
        VoiceModel.entries.forEach { assertEquals(it, VoiceModel.fromApiName(it.apiName)) }
        assertEquals(VoiceModel.QUALITY, VoiceModel.fromApiName(null))
        assertEquals(VoiceModel.QUALITY, VoiceModel.fromApiName("unknown"))
    }
}
