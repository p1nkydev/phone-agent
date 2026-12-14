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

    @Test fun disclosureRemainsEvenWithoutRepeatedConsent() {
        val greeting = AssistantProfile(name="Аліса", askConsent=false).disclosure()
        assertTrue(greeting.contains("Аліса"))
        assertTrue(greeting.contains("ШІ"))
        assertTrue(greeting.contains("обробляє"))
        assertFalse(greeting.contains("згодні"))
        assertTrue(AssistantProfile().disclosure().contains("згодні"))
    }
}
