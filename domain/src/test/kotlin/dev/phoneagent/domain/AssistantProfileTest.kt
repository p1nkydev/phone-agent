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
        assertEquals("Привіт, я AI-помічник Кирила! Маєте хвильку?",
            profile.copy(askConsent=true).disclosure())
        assertEquals("Привіт, я AI-помічник Кирила! Зручно зараз?",
            profile.copy(askConsent=true, consentPrompt="Зручно зараз?").disclosure())
        assertEquals("Вітаю! Це Аліса, ШІ-помічник Кирила.", AssistantProfile(name="Аліса").intro())
    }

    @Test fun spokenOpeningAndStyle() {
        val p = AssistantProfile()
        assertEquals("Вітаю! Це Мія, ШІ-помічник Кирила. Маєте хвильку?", SpokenStyle.opening(p))
        assertEquals("Вітаю! Це Мія, ШІ-помічник Кирила.", SpokenStyle.opening(p.copy(opening="", askConsent=false)))
        assertEquals("Це Мія, ШІ-помічник Кирила. Добрий день!", SpokenStyle.opening(p.copy(opening="Добрий день!", askConsent=false)))
        assertEquals(AssistantProfile.DEFAULT_OPENING, p.copy(opening="Привіт! Я {name}, AI-помічник Кирила.").normalized().opening)
        assertEquals("Маєте хвильку?", AssistantProfile.migrateConsentPrompt("Можемо поговорити?"))
        assertEquals("Мій стиль", AssistantProfile.migrateStyle("Мій стиль"))
        assertTrue(SpokenStyle.forProfile(p).contains("гуцульським"))
    }

    @Test fun arbitraryOpeningIsNotValidatedOrRewritten() {
        val text = "  Привіт, це Мія, помічниця Кирила.  "
        assertEquals(text, AssistantProfile(opening=text, askConsent=false).disclosure())
        assertEquals("", AssistantProfile(opening="", askConsent=false).disclosure())
        assertEquals("Маєте хвильку?", AssistantProfile(opening="", askConsent=true).disclosure())
        val long = "Привіт! ".repeat(100)
        assertEquals(long, AssistantProfile(opening=long, askConsent=false).disclosure())
        assertEquals(AssistantProfile.DEFAULT_OPENING, AssistantProfile.migrateOpening(""))
        assertEquals("Маю коротке питання.", AssistantProfile.migrateOpening("Маю коротке питання."))
    }
}
