package dev.phoneagent.lab

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*
import android.net.*
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

internal data class Lamp(val id:String,val name:String,val online:Boolean,val on:Boolean,
    val level:Int?,val warmth:Int?,val mode:String?,val rgb:Boolean,val unknown:Boolean=false,val diagnostic:String="",val conflict:Boolean=false) {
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
    require(lamp.online || lamp.conflict)
    val commands=JSONArray()
    fun add(key:String,v:Any) { commands.put(JSONObject().put("code",key).put("value",v)) }
    when(op) {
        "on","off" -> add("switch_led",op=="on")
        "brightness","temperature" -> {
            require((lamp.on || lamp.conflict) && lamp.mode=="white")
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

internal fun lightFailure(e:Exception):String=when(e) {
    is LightError->e.hint
    is java.net.UnknownHostException->"DNS · не знайдено сервер Tuya"
    is java.net.SocketTimeoutException->"мережа · час очікування минув"
    is javax.net.ssl.SSLException->"не вдалося встановити захищене з’єднання"
    is java.io.IOException->"немає зв’язку з Tuya"
    is org.json.JSONException->"невідомий формат відповіді Tuya"
    is java.security.GeneralSecurityException->"не вдалося прочитати захищену відповідь"
    else->"збій (${e.javaClass.simpleName})"
}
internal fun Lamp.matches(op:String,value:Int):Boolean = online && !unknown && when(op) {
    "on" -> on
    "off" -> !on
    "brightness" -> on && level==value*10
    "temperature" -> on && warmth==value*10
    "white" -> on && mode=="white"
    "hue" -> on && mode=="colour"
    else -> false
}

internal fun Lamp.canDim() = online && on && !conflict && mode=="white" && level!=null

// A single consumer shares the serialized Smart Life session with remote commands.
// New gestures replace waiting values without clearing the currently displayed target.
internal class DimQueue {
    private val waiting = linkedMapOf<String,Int>()
    private var running = false
    val pending = MutableStateFlow<Map<String,Int>>(emptyMap())
    val failures = MutableStateFlow<Map<String,String>>(emptyMap())

    @Synchronized fun offer(id:String, percent:Int):Boolean {
        require(percent in 1..100)
        failures.value = failures.value - id
        pending.value = pending.value + (id to percent)
        waiting[id] = percent
        if (running) return false
        running = true
        return true
    }

    @Synchronized fun take():Pair<String,Int>? {
        val next = waiting.entries.firstOrNull()?.toPair()
        if (next == null) running = false else waiting.remove(next.first)
        return next
    }

    @Synchronized fun finish(id:String, error:String?) {
        if (id in waiting) return
        if (error != null) failures.value = failures.value + (id to error)
        pending.value = pending.value - id
    }
}

internal class LightControl(context:Context) {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = DimQueue()
    val pending = queue.pending
    val failures = queue.failures

    fun dim(id:String, percent:Int) {
        if (!queue.offer(id,percent)) return
        io.launch {
            while (true) {
                val (room,target) = queue.take() ?: break
                val result = run("brightness",value=target,id=room)
                queue.finish(room,if (result.problem) result.hint else null)
            }
        }
    }
    private val cm=requireNotNull(context.getSystemService(ConnectivityManager::class.java))
    private val prefs=context.getSharedPreferences("light_route",Context.MODE_PRIVATE)
    val mobile=MutableStateFlow(prefs.getBoolean("mobile",false))
    fun setMobile(enabled:Boolean) {
        prefs.edit().putBoolean("mobile",enabled).apply()
        mobile.value=enabled
    }
    private fun <T> routed(block:()->T):T {
        if(!mobile.value) return block()
        val queue=ArrayBlockingQueue<Network>(1)
        val callback=object:ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network:Network) { queue.offer(network) }
        }
        val request=NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        cm.requestNetwork(request,callback,12000)
        try {
            val network=queue.poll(13,TimeUnit.SECONDS) ?: throw LightError("Мобільна мережа недоступна. Перевір передачу даних.")
            return Sharing.via(network,block)
        } finally { runCatching { cm.unregisterNetworkCallback(callback) } }
    }
    private val vault=RockVault(context,"lights")
    private var user=""
    val ui=MutableStateFlow(Lighting(vault.paired))
    val usage=LightUsage(context.applicationContext)
    init { if(vault.paired) usage.schedule() }

    @Synchronized fun sampleLights() {
        if(!vault.paired || !usage.enabled.value) return
        val lamps=runCatching { routed { Sharing.list(Sharing.session(vault)) } }.getOrDefault(emptyList())
        usage.record(lamps)
        if(lamps.isNotEmpty()) ui.value=ui.value.copy(lamps=lamps,at=System.currentTimeMillis())
    }
    @Synchronized private fun task(local:Boolean=false,block:()->Lighting):Lighting {
        ui.value=ui.value.copy(busy=true,problem=false,hint="")
        val next=try { if(local) block() else routed(block) } catch(e:Exception) {
            ui.value.copy(paired=vault.paired,busy=false,problem=true,
                hint=lightFailure(e))
        }
        if(!local && next.paired && usage.enabled.value) {
            runCatching { usage.record(if(next.problem) emptyList() else next.lamps) }
        }
        ui.value=next
        return next
    }
    val nights=Nights(context.applicationContext)
    val heat=HeatStore(context.applicationContext)
    init { if(vault.paired && heat.active.value!=null) heat.history.schedule() }
    // Passive sampling is independent of the weather worker and never dispatches commands.
    @Synchronized fun observeFloors() {
        if(!vault.paired || !heat.history.enabled.value) return
        try {
            val snapshot=routed { Sharing.floors(Sharing.session(vault),null,null) }
            heat.history.record(snapshot.zones,heat.supply.value,heat.goals.value)
        } catch(e:Exception) {
            heat.history.record(emptyList(),heat.supply.value)
            heat.history.problem.value="Пропущено вимір · "+lightFailure(e)
        }
    }
    private fun observe(snapshot:Floors) {
        if(snapshot.zones.isNotEmpty()) heat.history.schedule()
        heat.history.record(snapshot.zones,heat.supply.value,heat.goals.value)
    }
    val applying=MutableStateFlow(false)
    private fun dispatch(scene:Scene,changes:List<HeatChange>,auto:Boolean,tick:Boolean) {
        if(!vault.paired || changes.isEmpty()) return
        applying.value=true
        floors.value=floors.value.copy(busy=true,failed=false,message="Перевіряю кімнати…")
        try {
            val result=routed {
                Sharing.scene(Sharing.session(vault),changes) { name ->
                    floors.value=floors.value.copy(message="Застосовую · $name")
                }
            }
            if(!result.failed) {
                if(tick) { if(auto) heat.confirmed(changes) }
                else {
                    heat.saveIncluded(result.zones.filter { it.reason.isBlank() },scene,changes)
                    changes.forEach { heat.saveBase(it,scene) }
                    if(auto) heat.start(scene,changes)
                }
            } else if(tick && auto) heat.report("Перевір непідтверджені кімнати")
            else heat.stop("Частину змін не підтверджено · автоматику зупинено")
            floors.value=result
            if(!result.failed) observe(result)
        } catch(e:Exception) {
            if(tick && auto) heat.report("Перевір непідтверджені кімнати")
            else heat.stop("Автоматику зупинено. Перевір фактичні значення.")
            floors.value=floors.value.copy(busy=false,failed=true,message=lightFailure(e)+" · деякі кімнати могли змінитися")
        } finally { applying.value=false }
    }
    @Synchronized fun applyScene(scene:Scene,changes:List<HeatChange>,auto:Boolean) {
        if(changes.isEmpty() || !vault.paired) return
        if(auto && (scene!=Scene.SMART || heat.weather.value?.fresh(System.currentTimeMillis())!=true)) {
            heat.report("Онови прогноз перед запуском")
            return
        }
        val home=changes.associate { it.zone.id to (heat.goals.value[it.zone.id]?.base ?: nights.original(it.zone)) }
        heat.stop()
        dispatch(scene,changes,auto,false)
        if(!floors.value.failed && scene in listOf(Scene.AWAY,Scene.HOME)) {
            if(scene==Scene.AWAY) changes.forEach { change ->
                home[change.zone.id]?.let { heat.saveBase(change.copy(base=it),Scene.HOME) }
            }
            nights.presence(scene,changes)
        }
    }
    private fun comfort(z:HeatingZone,base:Int,forecast:Outlook?):HeatChange =
        HeatChange(z,base,suggest(z,Scene.SMART,base,heat.climate(z.id),heat.supply.value,forecast,System.currentTimeMillis()))

    @Synchronized fun enableForecast() {
        if(heat.active.value!=null || floors.value.failed) return
        val forecast=heat.weather.value?.takeIf { it.fresh(System.currentTimeMillis()) } ?: heat.fetch()
        val changes=floors.value.zones.mapNotNull { z ->
            z.target?.takeIf { z.allows(it) }?.let { comfort(z,it,forecast) }
        }
        if(changes.isEmpty()) heat.report("Немає доступних кімнат")
        else applyScene(Scene.SMART,changes,true)
    }
    @Synchronized fun stopHeating() {
        if(heat.active.value==null) return
        val goals=heat.goals.value
        val restore=floors.value.zones.mapNotNull { z ->
            goals[z.id]?.takeIf { it.matches(z) && it.last!=it.base }?.let { comfort(z,it.base,null) }
        }
        val skipped=goals.values.count { it.last!=it.base }-restore.size
        heat.stop(if(skipped>0) "Не всі цілі відновлено. Перевір недоступні або змінені кімнати." else "")
        if(restore.isNotEmpty()) dispatch(Scene.HOME,restore,false,true)
    }
    val windowBusy=MutableStateFlow<String?>(null)
    val windowError=MutableStateFlow<Pair<String,String>?>(null)
    fun changeWindow(zone:HeatingZone) {
        if(!windowBusy.compareAndSet(null,zone.id)) return
        windowError.value=null
        try {
            synchronized(this) {
                if(!vault.paired) return
                val value=routed { Sharing.window(Sharing.session(vault),zone) }
                floors.value=floors.value.copy(zones=floors.value.zones.map {
                    if(it.id==zone.id) it.copy(window=value) else it
                })
            }
        } catch(e:Exception) { windowError.value=zone.id to lightFailure(e) }
        finally { windowBusy.value=null }
    }
    @Synchronized fun nightTick() {
        val n=nights.config.value
        if(!vault.paired) return
        val now=java.time.LocalDateTime.now(java.time.ZoneId.of("Europe/Kyiv"))
        val preparing=n.adaptive && (1..16).any { n.cycle(now.plusMinutes(it*15L))!=null }
        if(!nights.pending() && !preparing && n.cycle(now)==null) {
            nights.report(if(n.enabled) "Денний режим" else "Вимкнено")
            nights.stopIfIdle()
            return
        }
        try {
            routed {
                val s=Sharing.session(vault)
                val snapshot=Sharing.floors(s,null,null)
                floors.value=snapshot
                nights.reconcile(heat,snapshot.zones) { zone,raw ->
                    val after=Sharing.floors(s,zone,raw)
                    floors.value=after
                    check(!after.failed && after.zones.any { it.id==zone.id && it.target==raw })
                }
            }
            nights.stopIfIdle()
        } catch(e:Exception) { nights.report("Перевір нічні цілі · "+lightFailure(e)) }
    }
    @Synchronized fun weatherTick(forecast:Outlook) {
        val scene=heat.active.value?.let { Scene.valueOf(it) } ?: return
        if(!vault.paired || !forecast.fresh(System.currentTimeMillis())) return
        try {
            val current=routed { Sharing.floors(Sharing.session(vault),null,null) }
            observe(current)
            val changes=heat.automatic(scene,current.zones.filterNot { nights.held(it.id) },forecast)
            if(changes.isEmpty()) floors.value=current
            else dispatch(scene,changes,true,true)
            if(heat.active.value!=null && !floors.value.failed) {
                val time=java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())
                heat.report("$time · за прогнозом змінено кімнат — ${changes.size}")
            }
        } catch(e:Exception) { heat.report("Авто · "+lightFailure(e)) }
    }
    val floors=MutableStateFlow(Floors())
    @Synchronized fun loadFloors(expected:HeatingZone?=null,raw:Int?=null) {
        if (!vault.paired) return
        if(expected!=null && raw!=null && heat.active.value!=null) {
            if(expected.allows(raw)) dispatch(Scene.SMART,listOf(comfort(expected,raw,heat.weather.value)),true,true)
            return
        }
        floors.value=floors.value.copy(busy=true,message="",failed=false)
        floors.value=try {
            routed { Sharing.floors(Sharing.session(vault),expected,raw) }.also { if(!it.failed) observe(it) }
        } catch(e:Exception) {
            floors.value.copy(busy=false,failed=true,message=lightFailure(e)+" · онови дані перед наступною зміною")
        }
    }
    fun begin(code:String)=task {
        user=code.trim()
        Lighting(false,qr=Sharing.qr(user))
    }
    fun finish()=task {
        vault.save(Sharing.signIn(user,requireNotNull(ui.value.qr)))
        usage.schedule()
        user=""
        ui.value=Lighting(true,busy=true)
        Lighting(true,Sharing.list(Sharing.session(vault)),at=System.currentTimeMillis())
    }
    fun reset()=task(local=true) { usage.clear(); nights.clear(); heat.clear(); floors.value=Floors(); user="";vault.forget();failures.value=emptyMap();Lighting(false) }
    fun run(op:String="status",rooms:List<String> = emptyList(),value:Int=0,all:Boolean=false,id:String?=null):Lighting=task {
        val s=Sharing.session(vault)
        val current=Sharing.list(s)
        if(op=="status") return@task Lighting(true,current,at=System.currentTimeMillis())
        runCatching { usage.record(current) }
        val targets=if(id!=null) listOf(current.single { it.id==id }) else selectLamps(current,rooms,all)
        val active=targets.filter { it.online || (id!=null && it.conflict) }
        val skipped=(targets-active.toSet()).map { it.name }
        if(active.isEmpty()) return@task Lighting(true,current,hint="Немає підтвердженого зв’язку. Перевір діагностику.",problem=true,at=System.currentTimeMillis())
        val work=active.map { it to lightCommands(it,op,value) }
        val errors=mutableListOf<String>()
        val sent=mutableListOf<Lamp>()
        work.forEach { (lamp,commands) ->
            try {
                Sharing.send(s,lamp,commands)
                sent.add(lamp)
            } catch(e:Exception) { errors.add("${lamp.name} · відправлення: ${lightFailure(e)}") }
        }
        var after=current
        var readIssue:String?=null
        if(sent.isNotEmpty()) {
            for(wait in listOf(1100L,2100L)) {
                Thread.sleep(wait)
                try {
                    after=Sharing.list(s)
                    if(sent.all { lamp -> after.any { it.id==lamp.id && it.matches(op,value) } }) break
                } catch(e:Exception) { readIssue=lightFailure(e); break }
            }
            for(lamp in sent) {
                val actual=after.find { it.id==lamp.id }
                val reason=when {
                    readIssue!=null -> "перевірка: $readIssue"
                    actual==null -> "пристрій не знайдено"
                    actual.matches(op,value) -> continue
                    actual.conflict -> "статуси суперечливі, перевір лампу"
                    !actual.online -> "зв’язок не підтверджено"
                    else -> "стан не змінився до очікуваного"
                }
                errors.add("${lamp.name} · Tuya прийняла запит, $reason")
            }
        }
        val message=buildList {
            if(errors.isNotEmpty()) add(errors.joinToString("\n"))
            else add(if(op=="hue") "Кольоровий режим увімкнено" else "Стан оновлено")
            if(skipped.isNotEmpty()) add("Пропущено недоступні: "+skipped.joinToString())
        }.joinToString(" · ")
        Lighting(true,after,hint=message,problem=errors.isNotEmpty(),at=System.currentTimeMillis())
    }
    fun remote(cmd:JSONObject,names:List<String>):JSONObject {
        val result=run(cmd.getString("operation"),names,cmd.optInt("value"),cmd.optBoolean("all"))
        return if(result.problem) JSONObject().put("issue",result.hint)
        else JSONObject().put("lights",JSONArray(result.lamps.map { it.report() })).put("note",listOf(result.hint, result.lamps.filter { it.unknown }.joinToString { it.name }.let { if(it.isBlank()) "" else "Стан невідомий: $it" }).filter { it.isNotBlank() }.joinToString(" · "))
    }
}
