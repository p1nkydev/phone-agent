package dev.phoneagent.lab

/** Owner preferences. No contact or call data is stored here. */
internal data class AssistantProfile(
    val name: String = "Мія",
    val voice: String = "marin",
    val style: String = "Говори українською невимушено і природно, як знайомий. Використовуй короткі репліки, слухай відповіді, доречно жартуй.",
    val opening: String = "",
    val askConsent: Boolean = true,
    val maxSeconds: Int = CallPolicy.DEFAULT_SECONDS,
    val greeting: String = ""
) {
    fun normalized() = copy(
        name = name.trim().take(40).filter { it.isLetterOrDigit() || it in " -'’" }.ifBlank { "Мія" },
        voice = if (voice == "cedar") "cedar" else "marin",
        style = style.trim().take(800),
        opening = opening.trim().take(250),
        maxSeconds = maxSeconds.coerceIn(CallPolicy.MIN_SECONDS, CallPolicy.MAX_SECONDS),
        greeting = greeting.trim().take(500)
    )

    // Default is only used until the owner supplies a valid custom greeting.
    fun defaultGreeting(): String =
        "Привіт! Я ${normalized().name}, голосовий ШІ-асистент Кирила. Розмову обробляє ШІ онлайн." +
            if (askConsent) " Чи згодні ви продовжити?" else ""

    fun isDisclosureValid(text: String): Boolean {
        val normalized = text.lowercase()
        val hasAi = Regex("""(?<![\p{L}])ші(?![\p{L}])""").containsMatchIn(normalized) ||
            normalized.contains("штучн")
        return normalized.contains("асистент") && hasAi &&
            normalized.contains("оброб") && normalized.contains("онлайн") &&
            (!askConsent || normalized.contains("згод"))
    }

    fun disclosure(): String = greeting.trim().take(500).takeIf { isDisclosureValid(it) } ?: defaultGreeting()

    fun greetingValid(): Boolean = greeting.isBlank() || isDisclosureValid(greeting.trim().take(500))
}
