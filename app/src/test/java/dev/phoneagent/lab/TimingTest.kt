package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class TimingTest {
    private val night=Night(enabled=true,start=60,end=480)
    private val midnight=LocalDateTime.of(2027,1,2,0,0)
    @Test fun crossesPreviousDay() {
        val t=NightTiming(120,180)
        assertNull(t.cycle(night,midnight.minusMinutes(61)))
        assertEquals("2027-01-02",t.cycle(night,midnight.minusHours(1)))
        assertEquals("2027-01-02",t.cycle(night,midnight.plusHours(4)))
        assertNull(t.cycle(night,midnight.plusHours(5)))
        assertNull(t.cycle(night.copy(enabled=false),midnight))
    }
    private fun plan(n:Night,temp:Double=5.0,water:Double=45.0,points:List<HeatSample> = emptyList())=
        timing(n,Climate(15.0,2.0),water,24.0,points,temp)
    @Test fun boundsAndManual() {
        assertEquals(NightTiming(),plan(night.copy(adaptive=false)))
        assertTrue(plan(night.copy(end=90)).warm<=15)
        assertTrue(plan(night,-10.0).cool<plan(night,15.0).cool)
        assertTrue(plan(night,water=30.0).warm>plan(night).warm)
        assertEquals(155,night.target(160,TempRange(10,155,300,5)))
    }
    @Test fun coolingSamplesOnlyChangeCooling() {
        val samples=(0..8).map { HeatSample(it*HALF_HOUR,260-it*5,200,450,false) }
        val learned=plan(night,points=samples)
        assertTrue(learned.cool<plan(night).cool)
        assertEquals(plan(night).warm,learned.warm)
    }
}