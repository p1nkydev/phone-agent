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
        assertEquals("Мене звати Мія. Я Мія. Зручно поговорити?", SpokenStyle.opening(p))
        assertEquals("Мене звати Мія.", SpokenStyle.opening(p.copy(opening="", askConsent=false)))
        assertEquals("Мене звати Мія. Добрий день!", SpokenStyle.opening(p.copy(opening="Добрий день!", askConsent=false)))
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
        assertEquals("Мене звати Аліса. Я Аліса.", SpokenStyle.opening(p.copy(name="Аліса", askConsent=false)))
        assertTrue(SpokenStyle.forProfile(p.copy(name="Аліса")).contains("say exactly «Мене звати Аліса.» only if asked"))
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
}
