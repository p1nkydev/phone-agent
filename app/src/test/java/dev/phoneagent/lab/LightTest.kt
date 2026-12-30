package dev.phoneagent.lab

import org.junit.Assert.*
import org.junit.Test

class LightTest {
    @Test fun migrateSamplesWithoutInventingMode() {
        val bytes=java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(bytes).use {
            it.writeInt(1); it.writeInt(1); it.writeUTF("room"); it.writeInt(1)
            it.writeLong(100L); it.writeShort(245); it.writeShort(250); it.writeShort(450); it.writeByte(1)
        }
        val old=readLogs(java.io.DataInputStream(bytes.toByteArray().inputStream()),100L)
        val first=old.getValue("room").points.single()
        assertEquals(0,first.comfort)
        val next=first.copy(time=HALF_HOUR,forecast=true,comfort=245)
        val logs=mapOf("room" to ThermalLog(listOf(first,next)))
        bytes.reset()
        writeLogs(java.io.DataOutputStream(bytes),logs)
        assertEquals(logs,readLogs(java.io.DataInputStream(bytes.toByteArray().inputStream()),HALF_HOUR))
    }
    @Test fun intervalsAndLegacySettings() {
        for(i in 0..15) assertEquals(i,rinseArea(i))
        assertEquals(6,rinseArea(20))
        assertEquals(6,rinseArea(60))
    }
    @Test fun comfortUsesUserGoalAndSkipsGapsAndTransitions() {
        val p=HeatSample(0L,252,255,450,true,250,true)
        val samples=listOf(p,p.copy(time=HALF_HOUR,actual=249),
            p.copy(time=2*HALF_HOUR,forecast=false),p.copy(time=3*HALF_HOUR,forecast=false),
            p.copy(time=4*HALF_HOUR),p.copy(time=8*HALF_HOUR),p.copy(time=9*HALF_HOUR,comfort=245))
        val s=ComfortSummary(samples,true)
        assertEquals(HALF_HOUR,s.total)
        assertEquals(2,s.peak)
        assertEquals(HALF_HOUR,s.warm)
        assertEquals(HALF_HOUR,s.corrected)
        assertEquals(HALF_HOUR,s.comfortable)
        assertEquals(HALF_HOUR,ComfortSummary(samples,false).total)
        assertEquals(0L,ComfortSummary(samples.map { it.copy(comfort=0) },false).total)
    }
    @Test fun goalOnlyAppliesToConfirmedThermostat() {
        val z=zone()
        val goal=ComfortGoal(z.name,z.range.toString(),245,250)
        assertTrue(goal.matches(z))
        assertFalse(goal.matches(z.copy(target=240)))
        assertFalse(goal.matches(zone(false)))
    }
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

    @Test fun dimmerOnlyForSupportedWhiteLightsWithoutConflicts() {
        assertTrue(lamp.canDim())
        assertFalse(lamp.copy(online=false, conflict=true).canDim())
        assertFalse(lamp.copy(online=false).canDim())
        assertFalse(lamp.copy(on=false).canDim())
        assertFalse(lamp.copy(mode="colour").canDim())
        assertFalse(lamp.copy(level=null).canDim())
    }

    private fun zone(online:Boolean=true,mode:String="manual",category:String="wk",scale:Int=1):HeatingZone {
        val limits=org.json.JSONObject("""{"unit":"℃","scale":$scale,"min":50,"max":350,"step":5}""")
        fun field(code:String,values:org.json.JSONObject)=org.json.JSONObject().put("type","Integer").put("code",code).put("values",values.toString())
        val target=field("temp_set",limits)
        val sensor=field("temp_current",org.json.JSONObject("""{"unit":"°C","scale":0}"""))
        val spec=org.json.JSONObject().put("functions",org.json.JSONArray().put(target))
            .put("status",org.json.JSONArray().put(sensor).put(target))
        return parseZone("a","Спальня",category,online,mapOf("temp_current" to 23,"temp_set" to 245,"mode" to mode),spec)
    }
    @Test fun independentTemperatureScalesAndLimits() {
        val z=zone()
        assertEquals(23.0,z.current!!,0.0)
        assertEquals(24.5,z.range!!.degrees(z.target!!),0.0)
        assertFalse(z.allows(251))
        assertFalse(z.allows(355))
        assertFalse(z.allows(45))
        val command=z.command(250)
        assertEquals(1,command.length())
        assertEquals("temp_set",command.getJSONObject(0).getString("code"))
        assertEquals(250,command.getJSONObject(0).getInt("value"))
    }
    @Test fun unsupportedOrOfflineZonesCannotWrite() {
        listOf(zone(false),zone(mode="auto"),zone(category="dj"),zone(scale=3)).forEach {
            assertThrows(IllegalArgumentException::class.java) { it.command(240) }
        }
    }

    @Test fun inlineTemperatureStepsRespectDeviceBoundsAndAvailability() {
        val room=zone()
        assertEquals(250,room.adjust(245,1)!!)
        assertEquals(245,room.adjust(250,-1)!!)
        assertNull(room.adjust(350,1))
        assertNull(room.adjust(50,-1))
        assertNull(room.adjust(248,1))
        assertNull(room.adjust(245,0))
        assertNull(zone(false).adjust(245,1))
        assertNull(zone(mode="auto").adjust(245,-1))
    }

    @Test fun forecastOnlyAdjustsSmartModeAndNeverCompounds() {
        val z=zone()
        val warm=Outlook(0,0.0,List(12){6.0})
        val cold=Outlook(0,0.0,List(12){-7.0})
        fun plan(scene:Scene,w:Outlook,t:Long=0L,room:HeatingZone=z.copy(current=24.5)) =
            suggest(room,scene,245,Climate(),45.0,w,t).raw
        assertEquals(240,plan(Scene.SMART,warm))
        assertEquals(250,plan(Scene.SMART,cold))
        assertEquals(250,plan(Scene.SMART,cold,room=z.copy(target=250)))
        assertEquals(245,plan(Scene.SMART,cold,6000000L))
        assertEquals(245,plan(Scene.SMART,warm,room=z))
        assertEquals(245,plan(Scene.SMART,cold,room=z.copy(current=25.0)))
        listOf(Scene.AWAY,Scene.NIGHT,Scene.HOME).forEach { assertEquals(245,plan(it,warm)) }
    }

    @Test fun areaSupplyAndLagAdjustLookAhead() {
        val normal=horizon(Climate(),45.0,24.0)
        assertTrue(normal<horizon(Climate(30.0),45.0,24.0))
        assertTrue(normal<horizon(Climate(),35.0,24.0))
        assertTrue(normal>horizon(Climate(lag=2.0),45.0,24.0))
        assertTrue(zone().copy(name="Ванна").initialOptIn())
        assertTrue(zone().copy(name="Коридор ").initialOptIn())
        assertFalse(zone().initialOptIn())
        assertEquals(235,scenarioTarget(zone(),245,Scene.NIGHT))
        assertEquals(225,scenarioTarget(zone(),245,Scene.AWAY))
    }
    @Test fun forecastUsesCompleteFutureHoursOnly() {
        val hours=org.json.JSONArray()
        val temps=org.json.JSONArray()
        for(i in 0..12) { hours.put(i*3600); temps.put(i) }
        val data=org.json.JSONObject().put("current",org.json.JSONObject().put("time",1800).put("temperature_2m",3))
            .put("hourly",org.json.JSONObject().put("time",hours).put("temperature_2m",temps))
        assertEquals(6.0,parseWeather(data,1800000).next[5],0.0)
        assertThrows(IllegalArgumentException::class.java) { parseWeather(data,9000000) }
        temps.put(3,org.json.JSONObject.NULL)
        assertThrows(Exception::class.java) { parseWeather(data,1800000) }
    }

    @Test fun humidityReadsSensorOnlyAndHandlesScale() {
        val spec=org.json.JSONObject("""{"status":[{"code":"humidity_current","type":"Integer","values":{"scale":1,"unit":"%RH","min":0,"max":1000}}]}""")
        val status=mapOf("humidity_current" to 435,"humidity_set" to 70)
        val zone=parseZone("a","Спальня","wk",true,status,spec)
        assertEquals("43,5%",humidityLabel(zone.humidity))
        assertNull(parseZone("a","Спальня","wk",false,status,spec).humidity)
        assertTrue(zone.diagnostic.contains("humidity_current = 435"))
        assertEquals("23%",humidityLabel(relativeHumidity(mapOf("humidity_value" to 23),org.json.JSONObject())))
        assertEquals("100%",humidityLabel(relativeHumidity(mapOf("va_humidity" to "100"),org.json.JSONObject())))
        assertNull(relativeHumidity(mapOf("humidity_set" to 50),spec))
        assertNull(relativeHumidity(mapOf("humidity_current" to 1001),spec))
        assertNull(relativeHumidity(mapOf("humidity_current" to -1),spec))
        assertNull(relativeHumidity(mapOf("humidity_current" to "NaN"),spec))
    }
}
