package dev.phoneagent.domain

/** Mono signed little-endian 16-bit PCM. Preserve a 3-sample remainder between API chunks. */
object PcmResample {
    fun to24k(input: ByteArray): ByteArray {
        require(input.size % 2 == 0)
        val output = ByteArray(input.size * 3)
        for (i in input.indices step 2) for (j in 0..2) {
            val at = i * 3 + j * 2
            output[at] = input[i]; output[at + 1] = input[i + 1]
        }
        return output
    }
    fun to8k(input: ByteArray): ByteArray {
        require(input.size % 6 == 0)
        val output = ByteArray(input.size / 3)
        fun sample(i: Int) = ((input[i].toInt() and 255) or (input[i + 1].toInt() shl 8)).toShort().toInt()
        for (i in input.indices step 6) {
            val value = (sample(i) + sample(i + 2) + sample(i + 4)) / 3
            output[i / 3] = value.toByte(); output[i / 3 + 1] = (value shr 8).toByte()
        }
        return output
    }
}
