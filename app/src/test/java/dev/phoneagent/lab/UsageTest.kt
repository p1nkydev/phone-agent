package dev.phoneagent.lab

import org.json.*
import org.junit.Assert.*
import org.junit.Test

class UsageTest {
    private val lamp=Lamp("a","Світло",true,true,700,null,"white",false)
    private val midnight=java.time.LocalDate.of(2026,12,1).atStartOfDay(homeZone).toInstant().toEpochMilli()
    @Test fun splitAndWeight() {
        val trace=LampTrace().add(midnight-600000,lamp).add(midnight+600000,lamp.copy(level=500))
        assertEquals(2,trace.days.size)
        val d=trace.days.values.fold(LightDay(),LightDay::plus)
        assertEquals(1200000L,d.lit)
        assertEquals(600L,d.weighted/d.white)
        assertEquals(trace,LampTrace.decode(trace.encode()))
        assertEquals(LampTrace(),LampTrace.decode(LampTrace().encode()))
    }
    @Test fun excludeUnknownAndLongGaps() {
        val start=LampTrace().add(midnight,lamp)
        for(missing in listOf(null,lamp.copy(online=false),lamp.copy(conflict=true),lamp.copy(unknown=true))) {
            assertTrue(start.add(midnight+60000,missing).add(midnight+120000,lamp).days.isEmpty())
        }
        assertTrue(start.add(midnight+3600001,lamp).days.isEmpty())
        assertEquals(30000L,start.add(midnight+60000,lamp.copy(on=false)).days.values.single().lit)
    }
    @Test fun retention() {
        val day=midnight/86400000
        val trace=LampTrace((day-500..day+2).associateWith { LightDay() }).add(midnight,null)
        assertEquals(365,trace.days.size)
        assertTrue(trace.encode().length<20000)
    }
    @Test fun summaryAndRecords() {
        val a=robotTotals(JSONArray("[50000,6123456789,80,[2,1,2]]"))
        assertEquals(6123.456789,a.area,.000001)
        assertEquals(listOf(2L,1L),a.ids)
        val r=cleanRun(JSONArray("[1695480236,1695483305,3069,58650000,0,1,2,3,56]"))
        assertEquals(58.65,r.area,.001)
        assertTrue(r.complete)
        assertEquals(r,cleanRun(JSONArray().put(JSONObject().put("begin",r.start).put("duration",3069)
            .put("area",58650000).put("complete",1))))
    }
}