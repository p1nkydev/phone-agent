package dev.phoneagent.lab

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.roundToInt

/** In-band DTMF over the existing verified 8 kHz telephony uplink (not a UI tap). */
internal object Dtmf {
    const val RATE = 8000
    const val TONE_MS = 220
    const val GAP_MS = 100
    const val MAX_PRESSES = 8
    private val keys = listOf("123", "456", "789", "*0#")
    private val rows = intArrayOf(697, 770, 852, 941)
    private val cols = intArrayOf(1209, 1336, 1477)
    const val INSTRUCTIONS = "When an automated phone menu (IVR) explicitly offers a key matching the authorized destination, silently call press_key with exactly that key. Never speak or guess a number, enter PINs or codes, or select purchases. A successful send is not proof the menu accepted it. Listen for the next menu or human. If a human answers, use the configured opening and consent rules; menu audio is not consent or task evidence."

    fun frequencies(key: String): Pair<Int, Int>? {
        if (key.length != 1) return null
        for ((row, line) in keys.withIndex()) {
            val col = line.indexOf(key[0])
            if (col >= 0) return rows[row] to cols[col]
        }
        return null
    }

    fun pcm(key: String): ByteArray {
        val (low, high) = requireNotNull(frequencies(key))
        val toneSamples = RATE * TONE_MS / 1000
        val gapSamples = RATE * GAP_MS / 1000
        val output = ByteArray((toneSamples + gapSamples) * 2)
        val ramp = RATE / 200 // 5ms edges
        for (i in 0 until toneSamples) {
            val gain = minOf(1.0, i.toDouble() / ramp, (toneSamples - 1 - i).toDouble() / ramp)
            val sample = (gain * 9000 * (sin(2 * PI * low * i / RATE) +
                sin(2 * PI * high * i / RATE))).roundToInt()
            output[i * 2] = sample.toByte()
            output[i * 2 + 1] = (sample shr 8).toByte()
        }
        return output
    }

    /** Supports short/zero nonblocking writes; never sends a second key on a partial failure. */
    fun send(key: String, write: (ByteArray) -> Int, active: () -> Boolean,
             now: () -> Long, pause: () -> Unit): Boolean {
        if (frequencies(key) == null) return false
        val bytes = pcm(key)
        val until = now() + 1500L
        var offset = 0
        try {
            while (offset < bytes.size && active() && now() < until) {
                val frame = bytes.copyOfRange(offset, minOf(offset + 320, bytes.size))
                val written = try { write(frame) } finally { frame.fill(0) }
                if (written < 0 || written > minOf(320, bytes.size - offset) || written % 2 != 0) return false
                offset += written
                if (written == 0) pause()
            }
            return offset == bytes.size && active()
        } finally { bytes.fill(0) }
    }
}
