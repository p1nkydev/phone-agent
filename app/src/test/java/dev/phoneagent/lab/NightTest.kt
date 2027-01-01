package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import org.json.JSONObject

class NightTest {
    @Test fun schedule() {
        val n=Night(enabled=true)
        val t=LocalDateTime.of(2027,1,1,22,0)
        assertNull(n.cycle(t.minusMinutes(1)))
        assertEquals("2027-01-01",n.cycle(t))
        assertEquals(n.cycle(t),n.cycle(t.plusHours(8)))
        assertNull(n.cycle(t.plusHours(9)))
        assertNull(Night().cycle(t))
        assertNull(n.copy(end=n.start).cycle(t))
        assertEquals(n.cycle(t),n.copy(end=1380).cycle(t))
    }
    @Test fun requiresWritableBoolean() {
        val spec=JSONObject("""{"functions":[{"code":"window_check","type":"Boolean"}]}""")
        assertEquals(false,windowSetting(spec,false))
        assertNull(windowSetting(spec,"false"))
        assertNull(windowSetting(JSONObject(),true))
    }
}