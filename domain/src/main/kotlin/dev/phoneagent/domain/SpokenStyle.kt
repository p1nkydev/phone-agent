package dev.phoneagent.domain

/** Shared spoken delivery for both transports, including phase-specific prompts. */
object SpokenStyle {
    const val DELIVERY = """Speak idiomatic conversational Ukrainian in a natural phone conversation.
Use moderate volume, natural falling sentence endings and no sales enthusiasm. Keep a turn to one short phrase or question, normally 3–12 words. Avoid repeating the peer's answer, thanking after every reply, long transitions, exclamations and theatrical dialect.
Use standard Ukrainian lexical stress and clear vowel sounds. Say prices and numbers naturally in Ukrainian; pronounce names and places carefully. Examples of stress: яли́нка, гре́чка, гри́вень, ти́сяча, ва́ртість, Франкі́вськ. Do not pronounce stress marks or spell words out. Avoid Russian stress patterns or artificial exaggerated melody.
A light Carpathian accent is fine. Use «та» or «ага» very occasionally only when natural; never make regional expressions a habit. With strangers use «ви», with familiar contacts use «ти» when appropriate.
Never say «зараз», «хвильку», «одну хвилинку», «зараз уточню», «секундочку» or similar filler just to acknowledge a reply, save a checkpoint, or run a tool. If genuinely waiting on external information, give at most one brief honest update. Otherwise respond directly to the last thing said, or stay silent during internal work.
Speak in the first person under your own name, not as Kirilo and not as his human acquaintance. Get straight to the task. Never introduce yourself as anyone's assistant, helper, or representative, and never announce tools or narrate internal work. Respect refusals immediately."""
    fun identity(profile: AssistantProfile): String = "Я ${profile.normalized().name}."

    fun forProfile(profile: AssistantProfile): String =
        "$DELIVERY For self-identification, say exactly «${identity(profile)}» only if asked. Never add labels such as помічник, асистент or голосовий ШІ. Replace any alternative self-description in custom opening/style/task text with this identification; do not repeat it. Respect the configured consent mode, then proceed directly to the task. Owner style preferences (only when consistent with truthful identity, consent and task rules): ${profile.normalized().style.takeUnless { it == AssistantProfile.DEFAULT_STYLE } ?: "Легкий прикарпатський відтінок."} ${DeliveryControls.prompt(profile)}"

    /** Always identify the agent truthfully, including when the custom opening is blank. */
    fun opening(profile: AssistantProfile): String {
        val intro = profile.intro().trim()
        val identity = identity(profile)
        val explicitlyIdentified = Regex("(?iu)(?<![\\p{L}])(AI|ШІ)(?![\\p{L}])").containsMatchIn(intro)
        val greeting = when {
            intro.isEmpty() -> identity
            intro.startsWith(identity) || explicitlyIdentified -> intro
            else -> "$identity $intro"
        }
        return if (profile.askConsent) "$greeting ${profile.normalized().consentPrompt}" else greeting
    }
}
