package dev.phoneagent.domain

import org.junit.Assert.*
import org.junit.Test

class AssistantProfileTest {
    @Test fun defaultsAndBounds() {
        assertEquals(120, AssistantProfile().maxSeconds)
        assertEquals(1, AssistantProfile(maxSeconds=0).normalized().maxSeconds)
        assertEquals(999, AssistantProfile(maxSeconds=999).normalized().maxSeconds)
        assertEquals(7200, AssistantProfile(maxSeconds=7200).normalized().maxSeconds)
        assertEquals(Int.MAX_VALUE, AssistantProfile(maxSeconds=Int.MAX_VALUE).normalized().maxSeconds)
        assertEquals("marin", AssistantProfile(voice="unknown").normalized().voice)
    }

    @Test fun customIntroductionDoesNotHaveCannedWords() {
        val opening = "Привіт, я AI-помічник Кирила!"
        val profile = AssistantProfile(opening=opening, askConsent=false)
        assertEquals(opening, profile.disclosure())
        assertEquals("Привіт, я AI-помічник Кирила! Зручно поговорити?",
            profile.copy(askConsent=true).disclosure())
        assertEquals("Привіт, я AI-помічник Кирила! Зручно зараз?",
            profile.copy(askConsent=true, consentPrompt="Зручно зараз?").disclosure())
        assertEquals("Я Аліса.", AssistantProfile(name="Аліса").intro())
    }

    @Test fun spokenOpeningAndStyle() {
        val p = AssistantProfile()
        assertEquals("Я Мія. Зручно поговорити?", SpokenStyle.opening(p))
        assertEquals("Я Мія.", SpokenStyle.opening(p.copy(opening="", askConsent=false)))
        assertEquals("Я Мія. Добрий день!", SpokenStyle.opening(p.copy(opening="Добрий день!", askConsent=false)))
        assertEquals(AssistantProfile.DEFAULT_OPENING, p.copy(opening="Привіт! Я {name}, AI-помічник Кирила.").normalized().opening)
        assertEquals("Зручно поговорити?", AssistantProfile.migrateConsentPrompt("Можемо поговорити?"))
        assertEquals(AssistantProfile.DEFAULT_OPENING, p.copy(opening="Вітаю! Це {name}, ШІ-помічник Кирила.").normalized().opening)
        assertEquals("Зручно поговорити?", AssistantProfile.migrateConsentPrompt("Маєте хвильку?"))
        assertEquals("Я ШІ.", SpokenStyle.opening(p.copy(opening="Я ШІ.", askConsent=false)))
        assertFalse(SpokenStyle.opening(p).contains("Кирила"))
        assertEquals("Мій стиль", AssistantProfile.migrateStyle("Мій стиль"))
        assertTrue(SpokenStyle.forProfile(p).contains("прикарпатським"))
        assertEquals("Вітаю.", p.copy(opening="Вітаю.").normalized().opening)
        assertEquals(AssistantProfile.DEFAULT_OPENING, AssistantProfile.migrateOpening("Добрий день."))
        assertEquals("Привіт! Я {name}, голосовий ШІ.", AssistantProfile.migrateOpening("Привіт! Я {name}, голосовий ШІ."))
        assertEquals("Я Аліса.", SpokenStyle.opening(p.copy(name="Аліса", askConsent=false)))
        assertTrue(SpokenStyle.forProfile(p.copy(name="Аліса")).contains("say exactly «Я Аліса.» only if asked"))
    }

    @Test fun oldStockStyleMigratesWithoutOverwritingCustomStyle() {
        val previous = "Природна українська з легким прикарпатським, гуцульським відтінком. Доречні «та», «файно», «ага», «хвильку», «лиш». З незнайомими на «ви», з близькими на «ти», якщо це доречно. Без карикатури, награного акценту та надмірних діалектизмів."
        assertEquals(AssistantProfile.DEFAULT_STYLE, AssistantProfile(style=previous).normalized().style)
        assertEquals("Мій стиль", AssistantProfile(style="Мій стиль").normalized().style)
    }

    @Test fun arbitraryOpeningIsNotValidatedOrRewritten() {
        val text = "  Привіт, це Мія, помічниця Кирила.  "
        assertEquals(text, AssistantProfile(opening=text, askConsent=false).disclosure())
        assertEquals("", AssistantProfile(opening="", askConsent=false).disclosure())
        assertEquals("Зручно поговорити?", AssistantProfile(opening="", askConsent=true).disclosure())
        val long = "Привіт! ".repeat(100)
        assertEquals(long, AssistantProfile(opening=long, askConsent=false).disclosure())
        assertEquals(AssistantProfile.DEFAULT_OPENING, AssistantProfile.migrateOpening(""))
        assertEquals("Маю коротке питання.", AssistantProfile.migrateOpening("Маю коротке питання."))
    }

    @Test fun fullCatalogAndRealtimeFallback() {
        assertEquals(48, VoiceCatalog.live.distinct().size)
        VoiceCatalog.live.forEach {
            assertEquals(it, AssistantProfile(voice = it).normalized().voice)
            assertEquals(it, VoiceCatalog.select(VoiceModel.LIVE.apiName, it))
        }
        assertEquals("marin", VoiceCatalog.select(VoiceModel.CLASSIC.apiName, "yomna"))
        assertEquals("cedar", VoiceCatalog.select(VoiceModel.QUALITY.apiName, "cedar"))
    }

    @Test fun settingsAreBoundedAndReachSpeechPrompt() {
        val p = AssistantProfile(emotion = -1, tempo = 99).normalized()
        assertEquals(0, p.emotion)
        assertEquals(4, p.tempo)
        assertEquals(SpeakingMood.DRY, SpeakingMood.restore("missing"))
        assertEquals(4, SpeakingMood.entries.map { SpokenStyle.forProfile(AssistantProfile(mood = it)) }.distinct().size)
        assertTrue(SpokenStyle.forProfile(p).contains("almost flat"))
        assertTrue(SpokenStyle.forProfile(p).contains("fast but clearly articulated"))
    }
}
