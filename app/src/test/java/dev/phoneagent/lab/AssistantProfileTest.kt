package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class AssistantProfileTest {
    @Test fun defaultsAndBounds() {
        assertEquals(120, AssistantProfile().maxSeconds)
        assertEquals(30, AssistantProfile(maxSeconds=0).normalized().maxSeconds)
        assertEquals(600, AssistantProfile(maxSeconds=999).normalized().maxSeconds)
        assertEquals("marin", AssistantProfile(voice="unknown").normalized().voice)
    }

    @Test fun customIntroductionDoesNotHaveCannedWords() {
        val opening = "Привіт, я AI-помічник Кирила!"
        val profile = AssistantProfile(opening=opening, askConsent=false)
        assertTrue(profile.validOpening())
        assertEquals(opening, profile.disclosure())
        assertEquals("Привіт, я AI-помічник Кирила! Можемо поговорити?",
            profile.copy(askConsent=true).disclosure())
        assertEquals("Привіт, я AI-помічник Кирила! Зручно зараз?",
            profile.copy(askConsent=true, consentPrompt="Зручно зараз?").disclosure())
        assertEquals("Привіт! Я Аліса, AI-помічник Кирила.", AssistantProfile(name="Аліса").intro())
    }

    @Test fun disclosureWordingCanBeNatural() {
        listOf("AI-помічник", "ШІ асистент", "ей-ай помічниця", "штучний інтелект").forEach {
            assertTrue(it, AssistantProfile.identifiesAi(it))
        }
        assertFalse(AssistantProfile(opening="Привіт, це Кирило.").validOpening())
        assertEquals(AssistantProfile.DEFAULT_OPENING, AssistantProfile.migrateOpening(""))
        assertEquals("Привіт, я AI-помічник Кирила.", AssistantProfile.migrateOpening("Привіт, я AI-помічник Кирила."))
        assertTrue(AssistantProfile.migrateOpening("Маю коротке питання.").endsWith("Маю коротке питання."))
    }
}
