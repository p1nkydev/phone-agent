package dev.phoneagent.lab

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WindowReportTest {
    private fun device(value:Any,id:String="room")=JSONObject().put("category","wk")
        .put("online",true).put("id",id).put("status",JSONObject().put("window_check",value))

    @Test fun exactDetailOverridesCachedHomeList() {
        assertEquals(true,Sharing.windowReport(device(false),device(true)))
        assertEquals(false,Sharing.windowReport(device(true),device(false)))
        assertEquals(false,Sharing.windowReport(device(false),device(true,"another")))
    }
    @Test fun missingAndOfflineAreNotConfirmation() {
        assertNull(Sharing.windowReport(device(false),device(true).put("online",false)))
        assertNull(Sharing.windowReport(device(true).put("online",false),device(true)))
        assertNull(Sharing.windowReport(device(true),device("unknown")))
        assertEquals(true,Sharing.windowReport(device(1),null))
        assertEquals(false,Sharing.windowReport(device("0"),null))
    }
}
