package dev.phoneagent.lab

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*

internal data class Lamp(val id:String,val name:String,val online:Boolean,val on:Boolean,
    val level:Int?,val warmth:Int?,val mode:String?,val rgb:Boolean,val unknown:Boolean=false,val diagnostic:String="") {
    fun report()=JSONObject().put("name",name).put("online",online).apply {
        if(online) {
            put("on",on)
            put("mode",mode)
            if(mode=="white") { put("brightness",level?.div(10.0)); put("temperature",warmth?.div(10.0)) }
        }
    }
}
internal data class Lighting(val paired:Boolean,val lamps:List<Lamp> = emptyList(),val qr:String?=null,
    val busy:Boolean=false,val hint:String="",val problem:Boolean=false,val at:Long=0)

internal fun lightCommands(lamp:Lamp,op:String,value:Int):JSONArray {
    require(lamp.online)
    val commands=JSONArray()
    fun add(key:String,v:Any) { commands.put(JSONObject().put("code",key).put("value",v)) }
    when(op) {
        "on","off" -> add("switch_led",op=="on")
        "brightness","temperature" -> {
            require(lamp.on && lamp.mode=="white")
            if(op=="brightness") {
                require(value in 1..100 && lamp.level!=null)
                add("bright_value_v2",value*10)
            } else {
                require(value in 0..100 && lamp.warmth!=null)
                add("temp_value_v2",value*10)
            }
        }
        "white" -> { require(lamp.on && lamp.level!=null); add("work_mode","white") }
        "hue" -> {
            require(lamp.on && lamp.rgb && value in 0..359)
            add("work_mode","colour")
            add("colour_data_v2",JSONObject().put("h",value).put("s",1000).put("v",(lamp.level?:500).coerceIn(10,1000)).toString())
        }
        else -> throw LightError("Невідома команда.")
    }
    return commands
}
internal fun selectLamps(lamps:List<Lamp>,rooms:List<String>,all:Boolean):List<Lamp> {
    if(all && rooms.isEmpty()) return lamps
    if(all || rooms.isEmpty()) throw LightError("Вибери кімнату.")
    return rooms.map { name ->
        lamps.singleOrNull { it.name.equals(name.trim(),true) && name.isNotBlank() }
            ?: throw LightError("Назва відсутня або повторюється. Перевір кімнати в Smart Life.")
    }.distinctBy { it.id }
}

internal class LightControl(context:Context) {
    private val vault=RockVault(context,"lights")
    private var user=""
    val ui=MutableStateFlow(Lighting(vault.paired))
    @Synchronized private fun task(block:()->Lighting):Lighting {
        ui.value=ui.value.copy(busy=true,problem=false,hint="")
        val next=try { block() } catch(e:Exception) {
            ui.value.copy(paired=vault.paired,busy=false,problem=true,
                hint=(e as? LightError)?.hint?:"Стан не підтверджено. Онови дані або перепідключи Smart Life.")
        }
        ui.value=next
        return next
    }
    fun begin(code:String)=task {
        user=code.trim()
        Lighting(false,qr=Sharing.qr(user))
    }
    fun finish()=task {
        vault.save(Sharing.signIn(user,requireNotNull(ui.value.qr)))
        user=""
        ui.value=Lighting(true,busy=true)
        Lighting(true,Sharing.list(Sharing.session(vault)),at=System.currentTimeMillis())
    }
    fun reset()=task { user="";vault.forget();Lighting(false) }
    fun run(op:String="status",rooms:List<String> = emptyList(),value:Int=0,all:Boolean=false,id:String?=null):Lighting=task {
        val s=Sharing.session(vault)
        val current=Sharing.list(s)
        if(op=="status") return@task Lighting(true,current,at=System.currentTimeMillis())
        val targets=if(id!=null) listOf(current.single { it.id==id }) else selectLamps(current,rooms,all)
        val active=targets.filter { it.online }
        val skipped=targets.filterNot { it.online }.map { it.name }
        if(active.isEmpty()) return@task Lighting(true,current,hint="Немає доступних світильників.",problem=true,at=System.currentTimeMillis())
        val work=active.map { it to lightCommands(it,op,value) }
        val failed=mutableListOf<String>()
        work.forEach { (lamp,commands) ->
            if(op=="on" && lamp.on || op=="off" && !lamp.on) return@forEach
            try { Sharing.send(s,lamp,commands) } catch(e:Exception) { failed.add(lamp.name) }
        }
        Thread.sleep(1100)
        var after=Sharing.list(s)
        if(active.any { sent -> after.none { it.id==sent.id && it.online } }) {
            Thread.sleep(1400)
            after=Sharing.list(s)
        }
        for(lamp in active) {
            val actual=after.find { it.id==lamp.id && it.online }
            val ok=actual!=null && when(op) {
                "on" -> actual.on
                "off" -> !actual.on
                "brightness" -> actual.level==value*10
                "temperature" -> actual.warmth==value*10
                "white" -> actual.mode=="white"
                "hue" -> actual.mode=="colour"
                else -> false
            }
            if(!ok) failed.add(lamp.name)
        }
        val message=buildList {
            if(failed.isNotEmpty()) add("Не підтверджено: "+failed.distinct().joinToString())
            else add(if(op=="hue") "Кольоровий режим увімкнено" else "Стан оновлено")
            if(skipped.isNotEmpty()) add("Пропущено недоступні: "+skipped.joinToString())
        }.joinToString(" · ")
        Lighting(true,after,hint=message,problem=failed.isNotEmpty(),at=System.currentTimeMillis())
    }
    fun remote(cmd:JSONObject,names:List<String>):JSONObject {
        val result=run(cmd.getString("operation"),names,cmd.optInt("value"),cmd.optBoolean("all"))
        return if(result.problem) JSONObject().put("issue",result.hint)
        else JSONObject().put("lights",JSONArray(result.lamps.map { it.report() })).put("note",listOf(result.hint, result.lamps.filter { it.unknown }.joinToString { it.name }.let { if(it.isBlank()) "" else "Стан невідомий: $it" }).filter { it.isNotBlank() }.joinToString(" · "))
    }
}
