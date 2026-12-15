package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class AssistantProfileTest {
    @Test fun customGreetingReplacesDefaultButKeepsDisclosure() {
        val custom = "Йо! Це Мія, ШІ-асистент Кирила. Розмова обробляється онлайн."
        val profile = AssistantProfile(greeting = custom, askConsent = false)
        assertTrue(profile.greetingValid())
        assertEquals(custom, profile.disclosure())
        assertFalse(profile.copy(askConsent = true).greetingValid())
        assertTrue(profile.copy(greeting = "$custom Чи згодні поговорити?", askConsent = true).greetingValid())
        assertFalse(profile.copy(greeting = "Привіт, це Мія").greetingValid())
        assertEquals(profile.defaultGreeting(), profile.copy(greeting = "Привіт, це Мія").disclosure())
    }

    @Test fun defaultsAndBounds() {
        assertEquals(120, AssistantProfile().maxSeconds)
        assertEquals(30, AssistantProfile(maxSeconds=0).normalized().maxSeconds)
        assertEquals(600, AssistantProfile(maxSeconds=999).normalized().maxSeconds)
        assertEquals("marin", AssistantProfile(voice="unknown").normalized().voice)
    }

    @Test fun disclosureRemainsEvenWithoutRepeatedConsent() {
        val greeting = AssistantProfile(name="Аліса", askConsent=false).disclosure()
        assertTrue(greeting.contains("Аліса"))
        assertTrue(greeting.contains("ШІ"))
        assertTrue(greeting.contains("обробляє"))
        assertFalse(greeting.contains("згодні"))
        assertTrue(AssistantProfile().disclosure().contains("згодні"))
    }
}
