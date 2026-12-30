package dev.phoneagent.lab

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

internal data class Zone(val id: Int,val name: String,val ref: String)
internal data class Snapshot(val state: Int,val battery: Int,val error: Int,val fan: Int,
    val rooms: List<Zone>,val at: Long=System.currentTimeMillis(),
    val mop:MopStatus=MopStatus(),val seconds:Int=0,val area:Double=0.0,val cleaning:Int=0) {
    val paused get()=state==10 || (state==3 && cleaning==3)
    val title get() = when {
        error!=0 -> "Помилка $error"
        state==8 -> "На базі"
        paused -> "На паузі"
        state==3 -> "Очікує"
        state==6 -> "Повертається"
        state==10 -> "На паузі"
        state in listOf(5,17,18) -> "Прибирає"
        else -> "Стан $state"
    }
    fun report() = JSONObject().put("state",state).put("battery",battery).put("error",error).put("fan",fan)
        .put("rooms",JSONArray(rooms.map { it.name }))
}
internal data class RockUi(val paired: Boolean,val sent: Boolean=false,val busy: Boolean=false,
    val snapshot: Snapshot?=null,val hint: String="",val problem: Boolean=false)

internal fun resolveRooms(names: List<String>, rooms: List<Zone>): List<Int> {
    if(names.isEmpty() || names.size>32) throw RockIssue("Вибери кімнати.")
    val ids = names.map { name ->
        rooms.singleOrNull { name.isNotBlank() && it.name.equals(name.trim(),true) && it.id>0 }?.id
            ?: throw RockIssue("Не вдалося однозначно визначити кімнату. Онови список.")
    }
    if(ids.distinct().size!=ids.size) throw RockIssue("Кімнати повторюються.")
    return ids
}

internal data class MopStatus(val tank:Boolean?=null,val bracket:Boolean?=null,val flow:Int?=null) {
    val ready get()=tank==true && bracket==true
    val issue get()=when {
        tank==false && bracket==false -> "Встанови бак і тримач швабри"
        tank==false -> "Встанови бак для води"
        bracket==false -> "Встанови тримач швабри"
        !ready -> "Не вдалося визначити бак або тримач"
        else -> null
    }
    companion object {
        fun read(s:JSONObject):MopStatus {
            fun flag(key:String)=when(s.opt(key)?.toString()) {
                "1","true" -> true
                "0","false" -> false
                else -> null
            }
            return MopStatus(flag("water_box_status"),flag("water_box_carriage_status"),
                s.opt("water_box_mode")?.toString()?.toIntOrNull())
        }
    }
}

// A detached bracket makes a dry start possible even on firmware that rejects
// pump commands without the mop. Never infer attachment from a saved flow.
internal fun prepareCleaning(fan:Int,water:Int,status:()->JSONObject,send:(String,Int)->Unit) {
    require(water in 200..203 && (fan==0 || fan in 101..104))
    fun checkReady(s:JSONObject):MopStatus {
        if(s.optInt("in_cleaning",0)==3 || s.optInt("state",-1) !in listOf(3,8) || s.optInt("error_code",-1)!=0)
            throw RockIssue("Робот зайнятий або має помилку. Онови стан.")
        val mop=MopStatus.read(s)
        if(water!=200 && !mop.ready) throw RockIssue(requireNotNull(mop.issue)+". Онови стан.")
        return mop
    }
    val before=status()
    val mop=checkReady(before)
    if(fan==0 && before.optInt("fan_power")==105) throw RockIssue("Вибери потужність всмоктування в параметрах прибирання.")
    val setFan=fan!=0 && fan!=before.optInt("fan_power")
    val needFlow=water!=200 || mop.bracket!=false
    if(setFan) send("set_custom_mode",fan)
    if(needFlow && (mop.flow!=water || setFan)) send("set_water_box_custom_mode",water)
    if(!setFan && (!needFlow || mop.flow==water)) return
    repeat(3) {
        val actual=status()
        val now=checkReady(actual)
        if((water==200 && now.bracket==false || now.flow==water) &&
            (fan==0 || actual.optInt("fan_power")==fan)) return
        if(it<2) Thread.sleep(450)
    }
    throw RockIssue("Робот не підтвердив параметри. Прибирання не запущено. Перевір налаштування Roborock.")
}

internal class RockControl(context: Context) {
    private val prefs=context.getSharedPreferences("last_clean",Context.MODE_PRIVATE)
    val lastFan get()=prefs.getInt("fan",104)
    val lastFlow get()=prefs.getInt("flow",203)
    val lastWet get()=prefs.getBoolean("wet",false)
    val lastPasses get()=prefs.getInt("passes",1)
    val cloth=ClothMonitor(context)
    val records=CleanUsage(context.applicationContext)

    @Synchronized fun loadUsage() {
        if(!vault.paired || cloth.state.value!=null || cloth.starting.value) return
        RockWire(vault.read()).connected { records.sync { method,args -> rpc(method,args) } }
    }
    private val vault = RockVault(context)
    private var login: RockLogin? = null
    val ui = MutableStateFlow(RockUi(vault.paired))
    private fun failure(t: Throwable) = (t as? RockIssue)?.hint ?: "Зв’язок із Roborock перервано. Онови стан або підключи акаунт знову."
    @Synchronized private fun task(block: () -> RockUi): RockUi {
        ui.update { it.copy(busy=true,hint="",problem=false) }
        val result = try { block() } catch(t: Exception) {
            ui.value.copy(paired=vault.paired,busy=false,hint=failure(t),problem=true,sent=login!=null)
        }
        ui.value = result
        return result
    }
    fun send(email: String) = task {
        login = RockLogin(email.trim()).also { it.send() }
        RockUi(false,sent=true)
    }
    fun verify(code: String) = task {
        vault.save(requireNotNull(login).login(code.trim()))
        login = null
        readOrAct("status",emptyList(),1,0,null)
    }
    fun forget() = task { cloth.end(); records.clear(); vault.forget(); login=null; RockUi(false) }
    fun run(action: String="status",names: List<String> = emptyList(),passes: Int=1,fan: Int=0,
            expected: List<Zone>?=null,water:Int=200) = task {
        if(!vault.paired) throw RockIssue("Підключи Roborock на телефоні.")
        readOrAct(action,names,passes,fan,expected,water).also { result ->
            if(action in listOf("stop","dock")) cloth.end()
            if(action=="clean" && expected!=null && !result.problem && result.snapshot?.error==0 && fan in 101..104) {
                val edit=prefs.edit().putInt("fan",fan).putInt("passes",passes).putBoolean("wet",water!=200)
                if(water in 201..203) edit.putInt("flow",water)
                edit.apply()
            }
        }
    }
    @Synchronized fun inspectCloth(resume:Boolean=false):Snapshot? {
        val session=cloth.state.value ?: return null
        if(!vault.paired) return null
        return RockWire(vault.read()).connected {
            fun read():Snapshot {
                val raw=rpc("get_status")
                val s=if(raw is JSONArray) raw.getJSONObject(0) else raw as JSONObject
                return Snapshot(s.getInt("state"),s.getInt("battery"),s.getInt("error_code"),s.optInt("fan_power"),
                    ui.value.snapshot?.rooms.orEmpty(),mop=MopStatus.read(s),seconds=s.getInt("clean_time"),
                    area=s.getLong("clean_area")/1000000.0,cleaning=s.optInt("in_cleaning"))
            }
            var s=read()
            val decision=session.check(s)
            if(resume) {
                if(decision!=ClothStep.WAIT || !s.mop.ready || s.mop.flow!=session.water)
                    throw RockIssue("Перевір паузу, бак і тримач. Відновлення не виконано.")
                rpc("resume_segment_clean")
                Thread.sleep(1400)
                s=read()
            } else if(decision==ClothStep.PAUSE && cloth.state.value==session && cloth.allowed()) {
                rpc("app_pause")
                Thread.sleep(1100)
                s=read()
                if(!s.paused) {
                    Thread.sleep(1300)
                    s=read()
                }
                if(!s.paused) throw RockIssue("Паузу не підтверджено. Перевір робот.")
            }
            if(cloth.state.value==session) {
                cloth.accept(session,s)
                ui.value=RockUi(true,snapshot=s)
            }
            s
        }
    }
    fun continueWet()=task {
        val s=inspectCloth(true) ?: throw RockIssue("Онови стан робота.")
        if(s.state !in listOf(5,18)) throw RockIssue("Продовження не підтверджено. Онови стан.")
        RockUi(true,snapshot=s)
    }
    private fun readOrAct(action: String,names: List<String>,passes: Int,fan: Int,expected: List<Zone>?,water:Int=200): RockUi {
        val cfg = vault.read()
        val labels = cfg.getJSONObject("names")
        return RockWire(cfg).connected {
            fun status(): JSONObject = when(val raw=rpc("get_status")) {
                is JSONArray -> raw.getJSONObject(0)
                else -> raw as JSONObject
            }
            fun zones(): List<Zone> {
                val raw = rpc("get_room_mapping") as JSONArray
                val list = if(raw.length()==2 && raw.optJSONArray(0)==null) JSONArray().put(raw) else raw
                return List(list.length()) { index ->
                    val pair = list.getJSONArray(index)
                    val ref = pair.getString(1)
                    Zone(pair.getInt(0),labels.optString(ref,""),ref)
                }.filter { it.name.isNotBlank() }.sortedBy { it.id }
            }
            val previous = ui.value.snapshot
            var rooms = previous?.rooms.orEmpty()
            when(action) {
                "pause" -> rpc("app_pause")
                "stop" -> rpc("app_stop")
                "dock" -> rpc("app_charge")
                "status" -> rooms=zones()
                "clean" -> {
                    rooms=zones()
                    if(expected!=null && expected!=rooms) throw RockIssue("Карта змінилась. Онови список кімнат.")
                    val ids=resolveRooms(names,rooms)
                    require(passes in 1..3 && (fan==0 || fan in 101..104))
                    prepareCleaning(fan,water,::status) { method,value -> rpc(method,JSONArray().put(value)) }
                    rpc("app_segment_clean",JSONArray().put(JSONObject().put("segments",JSONArray(ids)).put("repeat",passes)))
                }
                else -> throw RockIssue("Невідома команда.")
            }
            if(action!="status") Thread.sleep(1200)
            var s=status()
            if(action=="clean" && s.optInt("state") in listOf(3,8)) {
                Thread.sleep(1700)
                s=status()
            }
            val pending=action=="clean" && s.optInt("state") !in listOf(5,17,18)
            RockUi(true,problem=pending,snapshot=Snapshot(s.getInt("state"),s.getInt("battery"),s.optInt("error_code"),
                s.optInt("fan_power"),rooms,mop=MopStatus.read(s),seconds=s.optInt("clean_time"),
                area=s.optLong("clean_area")/1000000.0,cleaning=s.optInt("in_cleaning")),hint=when {
                    action=="status" -> ""
                    pending -> "Старт ще не підтверджено. Онови стан."
                    else -> "Робот підтвердив команду"
                })
        }
    }
}
