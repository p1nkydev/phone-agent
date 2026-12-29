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
}