package dev.phoneagent.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PcmTest {
    @Test fun silenceAndBounds() {
        assertEquals(Pcm.Level(0.0, 0), Pcm.level(shortArrayOf(0, 0), 2))
        val full = Pcm.level(shortArrayOf(Short.MIN_VALUE, Short.MIN_VALUE), 2)
        assertEquals(1.0, full.rms, 0.0001)
        assertEquals(32768, full.peak)
    }

    @Test fun onlyMeasuresValidSamples() {
        val level = Pcm.level(shortArrayOf(16384, -16384, 32767), 2)
        assertEquals(0.5, level.rms, 0.0001)
        assertEquals(16384, level.peak)
        assertEquals(Pcm.Level(0.0, 0), Pcm.level(shortArrayOf(99), 0))
    }

    @Test fun toneIsBoundedAndFaded() {
        for (rate in listOf(8000, 16000)) {
            val samples = Pcm.testTone(rate)
            assertEquals(rate * 6 / 10, samples.size)
            assertEquals(0, samples.first().toInt())
            assertEquals(0, samples.last().toInt())
            assertTrue(samples.any { it != 0.toShort() })
            assertTrue(samples.all { abs(it.toInt()) <= 3933 })
        }
    }
}
