package dev.phoneagent.lab

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal object Pcm {
    data class Level(val rms: Double, val peak: Int)

    fun level(samples: ShortArray, count: Int): Level {
        require(count in 0..samples.size)
        if (count == 0) return Level(0.0, 0)
        var squares = 0.0
        var peak = 0
        for (i in 0 until count) {
            val sample = samples[i].toInt()
            squares += sample.toDouble() * sample
            peak = maxOf(peak, abs(sample))
        }
        return Level(sqrt(squares / count) / 32768.0, peak)
    }

    // Modest amplitude, faded edges. Two frequencies make the pulse easier to recognize.
    fun testTone(rate: Int): ShortArray {
        require(rate == 8000 || rate == 16000)
        val count = rate * 6 / 10
        val fade = rate / 100
        return ShortArray(count) { i ->
            val envelope = minOf(1.0, i.toDouble() / fade, (count - 1 - i).toDouble() / fade)
            val frequency = if (i < count / 2) 440.0 else 660.0
            val segmentSample = if (i < count / 2) i else i - count / 2
            val middleFade = minOf(1.0, abs(i - count / 2).toDouble() / fade)
            (sin(2 * PI * frequency * segmentSample / rate) * 32767 * 0.12 * envelope * middleFade)
                .roundToInt().toShort()
        }
    }
}
