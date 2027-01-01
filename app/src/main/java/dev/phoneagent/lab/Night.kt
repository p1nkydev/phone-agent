package dev.phoneagent.lab

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.koin.android.ext.android.get
import java.time.*
import kotlin.math.roundToInt
import java.util.concurrent.TimeUnit

internal data class Night(val enabled:Boolean=false,val start:Int=1320,val end:Int=420,
    val drop:Int=1,val rooms:Set<String> = emptySet(),val adaptive:Boolean=true) {
    fun target(base:Int,r:TempRange)=maxOf(r.min,base-(drop*r.factor.toDouble()/r.step).roundToInt()*r.step)
    fun cycle(time:LocalDateTime):String? {
        val m=time.hour*60+time.minute
        if(!enabled || start==end || (m-start+1440)%1440 >= (end-start+1440)%1440) return null
        return time.toLocalDate().minusDays(if(m<start) 1L else 0L).toString()
    }
}

internal class Nights(private val context:Context) {
    private val p=context.getSharedPreferences("floor_nights",0)
    val config=MutableStateFlow(Night(p.getBoolean("on",false),p.getInt("start",1320),
        p.getInt("end",420),p.getInt("drop",1),p.getStringSet("rooms",emptySet())!!.toSet(),p.getBoolean("adaptive",true)))
    val away=MutableStateFlow(p.getStringSet("away",emptySet())!!.toSet())
    fun presence(scene:Scene,changes:List<HeatChange>) {
        val edit=p.edit()
        val ids=changes.map { it.zone.id }
        val next=if(scene==Scene.AWAY) away.value+ids else away.value-ids.toSet()
        ids.forEach { edit.remove("held.$it").remove("skip.$it") }
        edit.putStringSet("away",next).apply()
        away.value=next
        if(config.value.enabled) save(config.value)
    }
    val status=MutableStateFlow(p.getString("status","").orEmpty())
    fun report(s:String) { status.value=s; p.edit().putString("status",s).apply() }
    fun pending()=p.all.keys.any { it.startsWith("held.") }
    fun held(id:String)=p.contains("held.$id")
    fun clear() {
        p.edit().clear().apply()
        away.value=emptySet()
        config.value=Night()
        status.value=""
        WorkManager.getInstance(context).cancelUniqueWork("night-floor")
    }
    @Synchronized fun stopIfIdle() {
        if(!config.value.enabled && !pending()) WorkManager.getInstance(context).cancelUniqueWork("night-floor")
    }
    @Synchronized fun save(n:Night) {
        require(!n.enabled || (n.start!=n.end && n.rooms.isNotEmpty() && n.drop in 1..5))
        p.edit().putBoolean("on",n.enabled).putInt("start",n.start).putInt("end",n.end)
            .putBoolean("adaptive",n.adaptive).putInt("drop",n.drop).putStringSet("rooms",n.rooms).apply()
        config.value=n
        val w=WorkManager.getInstance(context)
        val c=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        w.enqueueUniquePeriodicWork("night-floor",ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            PeriodicWorkRequestBuilder<NightWorker>(15,TimeUnit.MINUTES).setConstraints(c).build())
        report("Очікуємо перевірки Smart Life")
    }
    fun original(z:HeatingZone):Int? {
        val old=p.getString("held.${z.id}",null)?.let { JSONObject(it) }
        return if(old!=null && old.getInt("last")==z.target) old.getInt("base") else z.target
    }
    fun reconcile(heat:HeatStore,zones:List<HeatingZone>,paused:Set<String> = emptySet(),write:(HeatingZone,Int)->Unit) {
        val n=config.value
        val now=LocalDateTime.now(ZoneId.of("Europe/Kyiv"))
        val selected=if(n.enabled) n.rooms-away.value else emptySet()
        val ids=selected+p.all.keys.filter { it.startsWith("held.") }.map { it.removePrefix("held.") }
        val missed=mutableListOf<String>()
        for(id in ids) {
            if(id in paused) continue
            val key="held.$id"
            val z=zones.singleOrNull { it.id==id }
            if(z==null || z.range==null || z.target==null || !z.allows(z.target)) {
                missed.add(z?.name?:"Кімната недоступна")
                continue
            }
            val old=p.getString(key,null)?.let { JSONObject(it) }
            if(old!=null && (old.getString("name")!=z.name || old.getString("range")!=z.range.toString() ||
                z.target!=old.getInt("last"))) {
                p.edit().remove(key).putString("skip.$id",old.optString("cycle",n.cycle(now).orEmpty())).apply()
                continue
            }
            val base=old?.getInt("base")?:z.target
            val plan=heat.nightTiming(n,z,base,System.currentTimeMillis())
            // Keep the start stable once cooling has begun, even as the forecast changes.
            val sameSchedule=old!=null && old.optInt("bed",-1)==n.start && old.optInt("wake",-1)==n.end
            val activePlan=if(n.adaptive && sameSchedule) plan.copy(cool=old!!.optInt("cool",plan.cool)) else plan
            val cycle=activePlan.cycle(n,now)
            if(id in selected && cycle!=null) {
                if(p.getString("skip.$id",null)==cycle) continue
                val target=n.target(base,z.range)
                if(!z.allows(target)) { missed.add(z.name); continue }
                if(target==z.target) continue
                val record=JSONObject().put("name",z.name).put("range",z.range.toString())
                    .put("base",base).put("last",target).put("cycle",cycle)
                    .put("cool",activePlan.cool).put("bed",n.start).put("wake",n.end)
                check(p.edit().putString(key,record.toString()).commit())
                write(z,target)
            } else {
                if(z.target!=base) write(z,base)
                val edit=p.edit().remove(key)
                if(old!=null && id in selected && n.adaptive && n.cycle(now)!=null)
                    edit.putString("skip.$id",n.cycle(now))
                edit.apply()
            }
        }
        report(when {
            missed.isNotEmpty() -> "Недоступно · "+missed.joinToString()
            pending() -> "Діє нічне зниження"
            !n.enabled -> "Вимкнено"
            selected.isEmpty() && away.value.isNotEmpty() -> "Розклад на паузі"
            n.cycle(now)!=null -> "Ніч · без додаткових змін"
            else -> "Денний режим"
        })
    }
}

class NightWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val control=(applicationContext as android.app.Application).get<LightControl>()
        val cfg=control.nights.config.value
        if(cfg.enabled && cfg.adaptive && control.heat.weather.value?.fresh(System.currentTimeMillis())!=true)
            control.heat.fetch()
        control.nightTick()
        Result.success()
    }
}
