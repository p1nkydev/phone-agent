package dev.phoneagent.lab

/** Same narrow domestic E.164 allowlist as the private bridge. No wildcards, MMI or short codes. */
internal object CallPolicy {
    const val PCM_RATE = 8_000
    const val API_RATE = 24_000
    const val MAX_SECONDS = 120
    fun allowed(number: String): Boolean {
        if (!Regex("^\\+380[3-9][0-9]{8}$").matches(number)) return false
        val national = number.substring(4)
        return !national.startsWith("800") && !national.startsWith("900") && !national.startsWith("70")
    }
}
