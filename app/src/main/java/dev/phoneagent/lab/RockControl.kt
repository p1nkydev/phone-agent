package dev.phoneagent.lab

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

internal data class Zone(val id: Int,val name: String,val ref: String)
internal data class Snapshot(val state: Int,val battery: Int,val error: Int,val fan: Int,
    val rooms: List<Zone>,val at: Long=System.currentTimeMillis()) {
    val title get() = when {
        error!=0 -> "Помилка $error"
        state==8 -> "На базі"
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

internal class RockControl(context: Context) {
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
    fun forget() = task { vault.forget(); login=null; RockUi(false) }
    fun run(action: String="status",names: List<String> = emptyList(),passes: Int=1,fan: Int=0,
            expected: List<Zone>?=null) = task {
        if(!vault.paired) throw RockIssue("Підключи Roborock на телефоні.")
        readOrAct(action,names,passes,fan,expected)
    }
    private fun readOrAct(action: String,names: List<String>,passes: Int,fan: Int,expected: List<Zone>?): RockUi {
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
                    val before=status()
                    if(before.getInt("state") !in listOf(3,8) || before.optInt("error_code")!=0)
                        throw RockIssue("Робот зайнятий або має помилку. Онови стан.")
                    rooms=zones()
                    if(expected!=null && expected!=rooms) throw RockIssue("Карта змінилась. Онови список кімнат.")
                    val ids=resolveRooms(names,rooms)
                    require(passes in 1..3 && (fan==0 || fan in 101..104))
                    if(fan!=0 && fan!=before.optInt("fan_power")) rpc("set_custom_mode",JSONArray().put(fan))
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
            RockUi(true,snapshot=Snapshot(s.getInt("state"),s.getInt("battery"),s.optInt("error_code"),
                s.optInt("fan_power"),rooms),hint=if(action=="status") "" else "Робот підтвердив команду")
        }
    }
}
