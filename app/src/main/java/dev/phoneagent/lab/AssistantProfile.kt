package dev.phoneagent.lab

/** Owner preferences. No contact or call data is stored here. */
internal data class AssistantProfile(
    val name: String = "Мія",
    val voice: String = "marin",
    val style: String = "Говори українською невимушено і природно, як знайомий. Використовуй короткі репліки, слухай відповіді, доречно жартуй.",
    val opening: String = DEFAULT_OPENING,
    val consentPrompt: String = DEFAULT_CONSENT_PROMPT,
    val askConsent: Boolean = true,
    val maxSeconds: Int = CallPolicy.DEFAULT_SECONDS
) {
    companion object {
        const val DEFAULT_OPENING = "Привіт! Я {name}, AI-помічник Кирила."
        const val DEFAULT_CONSENT_PROMPT = "Можемо поговорити?"
        /** v0.3.5 stored optional opening words. Preserve the owner's text exactly. */
        fun migrateOpening(legacy: String?): String =
            legacy?.takeIf { it.isNotBlank() } ?: DEFAULT_OPENING
    }

    fun normalized() = copy(
        name = name.trim().take(40).filter { it.isLetterOrDigit() || it in " -'’" }.ifBlank { "Мія" },
        voice = if (voice == "cedar") "cedar" else "marin",
        style = style.trim().take(800),
        consentPrompt = consentPrompt.trim().take(160).ifBlank { DEFAULT_CONSENT_PROMPT },
        maxSeconds = maxSeconds.coerceIn(CallPolicy.MIN_SECONDS, CallPolicy.MAX_SECONDS)
    )

    /** The user owns the complete opening; there is no mandatory canned sentence. */
    fun intro(): String = normalized().let { it.opening.replace("{name}", it.name) }

    /** An editable permission question is only appended when its separate mode is on. */
    fun disclosure(): String = if (!askConsent) intro() else listOfNotNull(intro().takeIf { it.isNotBlank() },
        normalized().consentPrompt).joinToString(" ")
}
