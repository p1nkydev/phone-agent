package dev.phoneagent.lab

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MopControlTest {
    private fun ready()=JSONObject("""{"water_box_status":1,"water_box_carriage_status":1,"water_box_mode":203,"fan_power":104,"state":8,"error_code":0}""")
    @Test fun savedWaterModeDoesNotMeanHardwareIsInstalled() {
        val old=ready().put("water_box_status",0).put("water_box_carriage_status",0)
        assertFalse(MopStatus.read(old).ready)
        assertEquals(false,MopStatus.read(old).bracket)
        assertNull(MopStatus.read(JSONObject()).tank)
        prepareCleaning(0,200,{old}) { _,_-> fail("No pump command needed without holder") }
        for(key in listOf("water_box_status","water_box_carriage_status")) {
            for(flag in listOf(0,2,JSONObject.NULL)) {
                val state=ready().put(key,flag)
                assertThrows(RockIssue::class.java) {
                    prepareCleaning(0,202,{state}) { _,_-> fail("Unexpected command") }
                }
            }
        }
    }

    @Test fun flowAndFanAreVerifiedBeforeStart() {
        for(flow in 200..203) {
            val state=ready()
            val sent=mutableListOf<Pair<String,Int>>()
            prepareCleaning(102,flow,{state}) { method,value ->
                sent.add(method to value)
                state.put(if(method=="set_custom_mode") "fan_power" else "water_box_mode",value)
            }
            assertEquals(listOf("set_custom_mode" to 102,"set_water_box_custom_mode" to flow),sent)
        }
    }

    @Test fun stopIfMopRemovedOrModeDidNotStick() {
        val state=ready()
        assertThrows(RockIssue::class.java) {
            prepareCleaning(0,201,{state}) { _,v -> state.put("water_box_mode",v).put("water_box_carriage_status",0) }
        }
        assertThrows(RockIssue::class.java) { prepareCleaning(0,200,{ready()}) { _,_-> } }
        assertThrows(RockIssue::class.java) { prepareCleaning(0,202,{ready().put("state",5)}) { _,_->fail() } }
        assertThrows(IllegalArgumentException::class.java) { prepareCleaning(0,204,{ready()}) { _,_->fail() } }
    }
}
