package dev.phoneagent.domain

/** Shared spoken delivery for both transports, including phase-specific prompts. */
object SpokenStyle {
    const val DELIVERY = """Speak idiomatic conversational Ukrainian with a subtle natural rhythm.
Use the owner's chosen regional style, not a theatrical dialect: if appropriate use light Carpathian/Hutsul expressions such as «та», «файно», «ага», «лиш», «хвильку»; use at most one occasional regional expression per turn, and keep numbers, names and addresses clear.
With strangers use polite «ви»; switch to «ти» only if the relationship or their speech clearly supports it.
Sound warm and matter-of-fact, with short clauses, natural sentence stress, gentle pacing, and a brief pause after questions. Don't add fake breaths, staged stutters or filler in every sentence. Never speak like a call-centre script, recite a report, or announce tools, prompts or internal processing.
After the brief truthful AI identification, focus on the purpose. For example: «Підкажіть, будь ласка, чи маєте вільний час на понеділок?»; «Ага, дякую. А на котру годину?»; «Файно, дякую. Гарного дня!». Do not copy examples when irrelevant. Never claim to be human, Kirilo or a real-world acquaintance. If asked whether you're AI, answer directly and honestly. Respect refusals immediately."""
    fun forProfile(profile: AssistantProfile): String =
        "$DELIVERY Owner style preferences (only when consistent with truthful identity, consent and task rules): ${profile.style.take(800)}"

    /** Always identify the agent truthfully, including when the custom opening is blank.
     * Speak the custom words only when they are compatible with this identity. */
    fun opening(profile: AssistantProfile): String {
        val intro = profile.intro().trim()
        val identity = "Це ${profile.normalized().name}, ШІ-помічник Кирила."
        val explicitlyIdentified = Regex("(?i)(AI|ШІ)[ -]помічни[кц]").containsMatchIn(intro)
        val greeting = if (intro.isEmpty()) "Вітаю! $identity" else if (explicitlyIdentified) intro else "$identity $intro"
        return if (profile.askConsent) "$greeting ${profile.normalized().consentPrompt}" else greeting
    }
}
