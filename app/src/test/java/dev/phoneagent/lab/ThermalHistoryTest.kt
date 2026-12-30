package dev.phoneagent.lab

import java.io.*
import org.junit.Assert.*
import org.junit.Test

class ThermalHistoryTest {
    private fun cycle(day:Int,delay:Int=4,relay:Boolean=true):List<HeatSample> =
        (0..delay+3).map { i ->
            val on=i>=2
            HeatSample(day*48*HALF_HOUR+i*HALF_HOUR,if(i>=delay+2) 222 else 220,
                if(on) 230 else 220,450,if(relay) on else null)
        }

    @Test fun boundedFileAndWindow() {
        val hours=(0..MAX_SAMPLES).map { HeatSample(it*HALF_HOUR,220,230,450,null) }
        val now=hours.last().time
        val points=window(hours,now,hours.last().copy(actual=223))
        assertEquals(672,points.size)
        assertEquals(HALF_HOUR,points.first().time)
        assertEquals(223,points.last().actual)
        val logs=(1..5).associate { "device-$it" to ThermalLog(points) }
        val bytes=ByteArrayOutputStream()
        writeLogs(DataOutputStream(bytes),logs)
        assertTrue(bytes.size()<52000)
        fun read(t:Long)=readLogs(DataInputStream(bytes.toByteArray().inputStream()),t)
        assertEquals(logs,read(now))
        assertTrue(read(now+MAX_SAMPLES*HALF_HOUR).isEmpty())
    }
    @Test fun relayAndFallbackLearnWithoutCompoundingArea() {
        assertNull(fitResponse((0..2).flatMap { cycle(it) }).hours)
        val fit=fitResponse((0..3).flatMap { cycle(it) }+cycle(4,14))
        assertEquals(2.0,fit.hours!!,.01)
        assertFalse(fit.inferred)
        assertEquals(2,horizon(Climate(50.0,8.0,fit),45.0,23.0))
        assertEquals(3,horizon(Climate(50.0,8.0,fit),35.0,23.0))
        val inferred=fitResponse((0..3).flatMap { cycle(it,6,false) })
        assertTrue(inferred.inferred)
        assertEquals(3.0,inferred.hours!!,.01)
        assertNull(relayState(mapOf("work_mode" to "heat")))
        assertEquals(true,relayState(mapOf("work_state" to "heating")))
        assertEquals(false,relayState(mapOf("work_state" to "idle")))
    }
    @Test fun gapsSpikesAndSupplyChangesDoNotTrain() {
        fun repeatCycles(edit:(List<HeatSample>)->List<HeatSample>)=(0..5).flatMap { edit(cycle(it)) }
        assertEquals(0,fitResponse(repeatCycles { it.take(3)+it.drop(6) }).cycles)
        assertEquals(0,fitResponse(repeatCycles { it.dropLast(1)+it.last().copy(actual=220) }).cycles)
        assertEquals(0,fitResponse(repeatCycles { it.mapIndexed { i,p -> if(i==4) p.copy(water=380) else p } }).cycles)
        assertNull(fitResponse(listOf(1,4,8,16,20).flatMapIndexed { index,d -> cycle(index,d) }).hours)
    }
}
