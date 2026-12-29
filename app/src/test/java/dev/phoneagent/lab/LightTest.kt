package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class LightTest {
    private val lamp=Lamp("1","Вітальня",true,true,1000,0,"white",true)
    @Test fun offlineAndAmbiguousRoomsAreNotCommanded() {
        assertThrows(IllegalArgumentException::class.java) { lightCommands(lamp.copy(online=false),"on",0) }
        assertThrows(LightError::class.java) { selectLamps(listOf(lamp,lamp.copy(id="2")),listOf("Вітальня"),false) }
        assertThrows(LightError::class.java) { selectLamps(listOf(lamp),emptyList(),false) }
        assertEquals(listOf(lamp),selectLamps(listOf(lamp),listOf("вітальня "),false))
    }
    @Test fun brightnessAndBounds() {
        val cmd=lightCommands(lamp,"brightness",30).getJSONObject(0)
        assertEquals("bright_value_v2",cmd.getString("code"))
        assertEquals(300,cmd.getInt("value"))
        assertThrows(IllegalArgumentException::class.java) { lightCommands(lamp,"brightness",101) }
        assertThrows(IllegalArgumentException::class.java) { lightCommands(lamp.copy(on=false),"brightness",10) }
    }
    @Test fun sharingSdkFixtures() {
        val key=Sharing.secret("example","abc")
        assertEquals("cef302952d236fc0",key)
        assertEquals("""{"homeId":"42"}""",Sharing.decode(key,"RW1hbndTY2FmSFNCr86voaHtHTqRRsCbYU4SUW6BZgRc2VZpFaLhCrWf5w=="))
        assertEquals("29afd13795364a3c12845cc69115f7057c3810597f2599418b871270e848628a",
            Sharing.signature("abc",linkedMapOf("X-appKey" to "abc","X-requestId" to "example","X-sid" to "","X-time" to "12","X-token" to "token"),"data"))
        assertEquals("Світло",Sharing.decode(key,Sharing.encode(key,"Світло")))
    }

    private fun summary()=org.json.JSONObject("""{"id":"abc","name":"Вітальня ","online":false,"status":[{"code":"switch_led","value":true},{"code":"bright_value_v2","value":1000},{"code":"work_mode","value":"white"}]}""")
    @Test fun conflictingReadingsDoNotShowPowerOrConfirmCommands() {
        val detail=org.json.JSONObject("""{"id":"abc","online":true,"status":{"bright_value_v2":300}}""")
        val result=Sharing.resolve(summary(),detail)
        assertFalse(result.online)
        assertTrue(result.conflict && result.unknown)
        assertFalse(result.matches("brightness",30))
        assertFalse(result.report().has("on"))
        assertEquals(false,lightCommands(result,"off",0).getJSONObject(0).getBoolean("value"))
        assertEquals("Вітальня",result.name)
        assertEquals(300,result.level!!)
        assertEquals("white",result.mode)
        assertFalse(Sharing.resolve(summary(),detail.put("id","other")).online)
    }
    @Test fun missingStatusIsNotOfflineAndCannotSwitch() {
        val entry=summary().apply { remove("online") }
        val lamp=Sharing.resolve(entry,null)
        assertTrue(lamp.unknown)
        assertThrows(IllegalArgumentException::class.java) { lightCommands(lamp,"on",0) }
        assertTrue(Sharing.resolve(entry.put("online",1),null).online)
        assertTrue(Sharing.resolve(entry.put("online","1"),null).online)
        val switchedOff=Sharing.resolve(entry,org.json.JSONObject("""{"id":"abc","online":0}"""))
        assertTrue(switchedOff.conflict && switchedOff.unknown)
        assertFalse(switchedOff.online)
        val bothOffline=Sharing.resolve(summary(),org.json.JSONObject("""{"id":"abc","online":0}"""))
        assertFalse(bothOffline.online || bothOffline.conflict || bothOffline.unknown)
        assertThrows(IllegalArgumentException::class.java) { lightCommands(bothOffline,"on",0) }
        assertTrue(Sharing.resolve(entry.apply { remove("status") },null).unknown)
    }

    @Test fun matchingPowerAndLevelAreNeeded() {
        assertTrue(lamp.matches("brightness",100))
        assertFalse(lamp.copy(on=false).matches("brightness",100))
        assertFalse(lamp.copy(online=false).matches("on",0))
        assertFalse(lamp.copy(unknown=true).matches("on",0))
        assertFalse(lamp.matches("off",0))
        assertTrue(lamp.copy(on=false).matches("off",0))
    }
    @Test fun errorsDoNotExposeSessionData() {
        assertTrue(lightFailure(java.net.UnknownHostException("secret")).contains("DNS"))
        assertFalse(lightFailure(java.io.IOException("secret")).contains("secret"))
        assertEquals("Tuya 42",lightFailure(LightError("Tuya 42")))
    }
    @Test fun latestReleaseWinsWhileOtherRoomsKeepTheirPlace() {
        val queue = DimQueue()
        assertTrue(queue.offer("a",30))
        assertEquals("a" to 30,queue.take())
        assertFalse(queue.offer("b",50))
        assertFalse(queue.offer("a",70))
        assertFalse(queue.offer("a",90))
        queue.finish("a","stale")
        assertTrue(queue.failures.value.isEmpty())
        assertEquals(mapOf("a" to 90,"b" to 50),queue.pending.value)
        assertEquals("b" to 50,queue.take())
        queue.finish("b","timeout")
        assertEquals("a" to 90,queue.take())
        queue.finish("a",null)
        assertNull(queue.take())
        assertTrue(queue.pending.value.isEmpty())
        assertEquals("timeout",queue.failures.value["b"])
        assertTrue(queue.offer("b",1))
        assertTrue(queue.failures.value.isEmpty())
    }

    @Test fun dimmerOnlyForSupportedWhiteLightsIncludingManualConflict() {
        assertTrue(lamp.canDim())
        assertTrue(lamp.copy(online=false, conflict=true).canDim())
        assertFalse(lamp.copy(online=false).canDim())
        assertFalse(lamp.copy(on=false).canDim())
        assertFalse(lamp.copy(mode="colour").canDim())
        assertFalse(lamp.copy(level=null).canDim())
    }
}
