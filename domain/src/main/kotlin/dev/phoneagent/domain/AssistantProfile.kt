package dev.phoneagent.domain

/** Owner preferences. No contact or call data is stored here. */
data class AssistantProfile(
    val name: String = "Мія",
    val voice: String = "marin",
    val style: String = DEFAULT_STYLE,
    val opening: String = DEFAULT_OPENING,
    val consentPrompt: String = DEFAULT_CONSENT_PROMPT,
    val askConsent: Boolean = true,
    val maxSeconds: Int = CallPolicy.DEFAULT_SECONDS,
    val mood: SpeakingMood = SpeakingMood.DRY,
    val emotion: Int = mood.energy,
    val tempo: Int = mood.pace
) {
    companion object {
        private const val LEGACY_OPENING = "Привіт! Я {name}, AI-помічник Кирила."
        private const val LEGACY_STYLE = "Говори українською невимушено і природно, як знайомий. Використовуй короткі репліки, слухай відповіді, доречно жартуй."
        private const val PREVIOUS_OPENING = "Вітаю! Це {name}, ШІ-помічник Кирила."
        private const val PREVIOUS_VOICE_OPENING = "Добрий день."
        const val DEFAULT_OPENING = "Я {name}."
        const val DEFAULT_CONSENT_PROMPT = "Зручно поговорити?"
        private const val PREVIOUS_STYLE = "Природна українська з легким прикарпатським, гуцульським відтінком. Доречні «та», «файно», «ага», «хвильку», «лиш». З незнайомими на «ви», з близькими на «ти», якщо це доречно. Без карикатури, награного акценту та надмірних діалектизмів."
        const val DEFAULT_STYLE = "Розмовна українська з легким прикарпатським відтінком. Короткі репліки, природні наголоси, без слів-паразитів."
        private const val OLD_NEUTRAL_STYLE = "Спокійна розмовна українська з легким прикарпатським відтінком. Нейтральна інтонація, короткі репліки, чіткі природні наголоси. Без вигуків, надмірної привітності, слів-паразитів і повторюваних пауз."
        fun migrateStyle(saved: String?): String = if (saved == null || saved == LEGACY_STYLE || saved == PREVIOUS_STYLE || saved == OLD_NEUTRAL_STYLE) DEFAULT_STYLE else saved
        fun migrateConsentPrompt(saved: String?): String = if (saved == null || saved == "Можемо поговорити?" || saved == "Маєте хвильку?") DEFAULT_CONSENT_PROMPT else saved
        /** Migrate stock legacy text; preserve custom words. */
        fun migrateOpening(legacy: String?): String =
            if (legacy == null || legacy == LEGACY_OPENING || legacy == PREVIOUS_OPENING || legacy == PREVIOUS_VOICE_OPENING || legacy.isBlank()) DEFAULT_OPENING else legacy
    }

    fun normalized() = copy(
        name = name.trim().take(40).filter { it.isLetterOrDigit() || it in " -'’" }.ifBlank { "Мія" },
        voice = voice.takeIf { it in VoiceCatalog.live } ?: "marin",
        emotion = emotion.coerceIn(0, 4),
        tempo = tempo.coerceIn(0, 4),
        style = migrateStyle(style).trim().take(800),
        opening = if (opening == LEGACY_OPENING || opening == PREVIOUS_OPENING || opening == PREVIOUS_VOICE_OPENING) DEFAULT_OPENING else opening,
        consentPrompt = migrateConsentPrompt(consentPrompt).trim().take(160).ifBlank { DEFAULT_CONSENT_PROMPT },
        maxSeconds = maxSeconds.coerceAtLeast(CallPolicy.MIN_SECONDS)
    )

    /** Resolve the editable text. SpokenStyle adds truthful identification when necessary. */
    fun intro(): String = normalized().let { it.opening.replace("{name}", it.name) }

    /** An editable permission question is only appended when its separate mode is on. */
    fun disclosure(): String = if (!askConsent) intro() else listOfNotNull(intro().takeIf { it.isNotBlank() },
        normalized().consentPrompt).joinToString(" ")
}
