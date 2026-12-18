package dev.phoneagent.domain

/** The command sender can explicitly select the known recipient type.
 * Unmarked calls retain automatic phone-menu detection. Never infer a recipient
 * type from the number, name, or a free-form task.
 */
enum class OpeningMode { AUTO, DIRECT, IVR }

data class CallOpening(val mode: OpeningMode, val task: String) {
    companion object {
        fun parse(task: String): CallOpening {
            val trimmed = task.trim()
            return when {
                trimmed == "[DIRECT]" || trimmed.startsWith("[DIRECT] ") -> CallOpening(OpeningMode.DIRECT, trimmed.removePrefix("[DIRECT]").trim())
                trimmed == "[IVR]" || trimmed.startsWith("[IVR] ") -> CallOpening(OpeningMode.IVR, trimmed.removePrefix("[IVR]").trim())
                else -> CallOpening(OpeningMode.AUTO, trimmed)
            }
        }
    }
}

/** The first human greeting is a different turn from the conversation itself. */
object OpeningTiming {
    const val FIRST_SILENCE_MS = 500
    const val FIRST_GRACE_MS = 150L
    const val NORMAL_SILENCE_MS = 1800
    const val NORMAL_GRACE_MS = 350L
    // Give an unknown number a short opportunity to start an automated greeting;
    // explicit IVR and post-key transfers retain the longer original allowance.
    fun silentWaitMs(mode: OpeningMode, presses: Int): Long =
        if (presses > 0) 12_000L else when (mode) {
            OpeningMode.DIRECT -> 0L
            OpeningMode.AUTO -> 1500L
            OpeningMode.IVR -> 3200L
        }
}
