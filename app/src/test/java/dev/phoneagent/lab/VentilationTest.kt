package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class VentilationTest {
    @Test fun rapidDrop() {
        val d=DraftDetector()
        assertFalse(d.sample(0,24.0))
        assertFalse(d.sample(60000,23.5))
        assertTrue(d.sample(120000,23.0))
        assertFalse(d.sample(180000,22.9))
    }
    @Test fun staleAndSlow() {
        val d=DraftDetector()
        for(i in 0..10) assertFalse(d.sample(i*60000L,25-i*.12))
        assertFalse(d.sample(1000000,19.0))
        assertFalse(d.sample(1000100,16.0))
    }
    @Test fun lowerWithinLimits() {
        val range=TempRange(10,50,300,5)
        assertEquals(205,ventTarget(range,23.3,250))
        assertEquals(160,ventTarget(range,17.0,210))
        assertNull(ventTarget(range,16.0,230))
        assertNull(ventTarget(range,25.0,200))
    }
    @Test fun externalChangeWins() {
        val r=TempRange(10,50,300,5)
        val z=HeatingZone("a","Room",true,22.0,190,r,"","")
        val p=Pause("Room",r.toString(),240,190,100000)
        assertTrue(p.matches(z))
        assertFalse(p.matches(z.copy(target=210)))
        assertFalse(p.matches(z.copy(name="Other")))
    }
}