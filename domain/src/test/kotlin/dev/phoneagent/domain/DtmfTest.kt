package dev.phoneagent.domain

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class DtmfTest {
    @Test fun standardKeysAndInvalidInputs() {
        assertEquals(697 to 1336, Dtmf.frequencies("2"))
        assertEquals(941 to 1209, Dtmf.frequencies("*"))
        assertEquals(941 to 1477, Dtmf.frequencies("#"))
        assertEquals(12, "0123456789*#".map { Dtmf.frequencies(it.toString()) }.toSet().size)
        listOf("", "12", "A", " 2", "２").forEach { assertNull(Dtmf.frequencies(it)) }
    }

    private fun energy(samples: ByteArray, frequency: Int): Double {
        var x = 0.0; var y = 0.0
        for (i in 0 until Dtmf.RATE * Dtmf.TONE_MS / 1000) {
            val sample = ((samples[i * 2].toInt() and 255) or (samples[i * 2 + 1].toInt() shl 8)).toShort().toInt()
            val phase = 2 * PI * frequency * i / Dtmf.RATE
            x += sample * cos(phase); y += sample * sin(phase)
        }
        return x*x + y*y
    }

    @Test fun everyToneHasCorrectFrequencyPairAndSilentGap() {
        val all = listOf(697, 770, 852, 941, 1209, 1336, 1477)
        for (key in "0123456789*#") {
            val pcm = Dtmf.pcm(key.toString())
            val pair = Dtmf.frequencies(key.toString())!!
            assertEquals((Dtmf.TONE_MS + Dtmf.GAP_MS) * Dtmf.RATE / 1000 * 2, pcm.size)
            assertEquals(setOf(pair.first, pair.second), all.sortedByDescending { energy(pcm, it) }.take(2).toSet())
            assertTrue(pcm.takeLast(Dtmf.GAP_MS * Dtmf.RATE / 1000 * 2).all { it == 0.toByte() })
        }
    }

    @Test fun shortWritesPreserveWaveform() {
        val received = ArrayList<Byte>(); var t = 0L; var attempts = 0
        assertTrue(Dtmf.send("2", { frame ->
            if (attempts++ % 3 == 0) 0 else minOf(64, frame.size).also { n -> received.addAll(frame.take(n)) }
        }, { true }, { t }, { t += 8 }))
        assertArrayEquals(Dtmf.pcm("2"), received.toByteArray())
    }

    @Test fun cancellationAndInvalidKeysFailClosed() {
        var writes = 0
        assertFalse(Dtmf.send("2", { writes++; it.size }, { writes < 1 }, { 0L }, {}))
        assertEquals(1, writes)
        assertFalse(Dtmf.send("bad", { error("must not write") }, { true }, { 0L }, {}))
        var t = 0L
        assertFalse(Dtmf.send("2", { 0 }, { true }, { t }, { t += 10 }))
    }

    @Test fun transferResetsConsentAndResultEvidence() {
        val gate = ConversationGate()
        gate.speechStarted("before"); gate.committed("before")
        assertTrue(gate.acceptConsent("Так, погоджуюсь"))
        assertTrue(gate.markQuestionPlayed())
        gate.speechStarted("reply"); gate.committed("reply")
        gate.resetForTransfer()
        assertFalse(gate.consented)
        assertFalse(gate.questionPlayed)
        assertEquals(0, gate.peerTurns)
        assertEquals(0, gate.taskReplies)
    }
}
