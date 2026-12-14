package dev.phoneagent.lab

/** Owner preferences. No contact or call data is stored here. */
internal data class AssistantProfile(
    val name: String = "Мія",
    val voice: String = "marin",
    val style: String = "Говори українською невимушено і природно, як знайомий. Використовуй короткі репліки, слухай відповіді, доречно жартуй.",
    val opening: String = "",
    val askConsent: Boolean = true,
    val maxSeconds: Int = CallPolicy.DEFAULT_SECONDS
) {
    fun normalized() = copy(
        name = name.trim().take(40).filter { it.isLetterOrDigit() || it in " -'’" }.ifBlank { "Мія" },
        voice = if (voice == "cedar") "cedar" else "marin",
        style = style.trim().take(800),
        opening = opening.trim().take(250),
        maxSeconds = maxSeconds.coerceIn(CallPolicy.MIN_SECONDS, CallPolicy.MAX_SECONDS)
    )

    // Identity and online AI disclosure are not optional. The owner can personalize
    // the rest of the introduction and choose to omit a repeated consent question
    // when the contact has already agreed to an AI-assisted call.
    fun disclosure(): String =
        "Привіт! Я ${normalized().name}, голосовий ШІ-асистент Кирила. Розмову обробляє ШІ онлайн." +
            if (askConsent) " Чи згодні ви продовжити?" else ""
}
