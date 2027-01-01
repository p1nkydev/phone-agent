package dev.phoneagent.lab

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.koin.android.ext.android.get
import java.time.*
import java.util.concurrent.TimeUnit

internal data class Night(val enabled:Boolean=false,val start:Int=1320,val end:Int=420,
    val drop:Int=1,val rooms:Set<String> = emptySet()) {
    fun cycle(time:LocalDateTime):String? {
        val m=time.hour*60+time.minute
        if(!enabled || start==end || (m-start+1440)%1440 >= (end-start+1440)%1440) return null
        return time.toLocalDate().minusDays(if(m<start) 1L else 0L).toString()
    }
}

internal class Nights(private val context:Context) {
    private val p=context.getSharedPreferences("floor_nights",0)
    val config=MutableStateFlow(Night(p.getBoolean("on",false),p.getInt("start",1320),
        p.getInt("end",420),p.getInt("drop",1),p.getStringSet("rooms",emptySet())!!.toSet()))
    val status=MutableStateFlow(p.getString("status","").orEmpty())
    fun report(s:String) { status.value=s; p.edit().putString("status",s).apply() }
    fun pending()=p.all.keys.any { it.startsWith("held.") }
    fun held(id:String)=p.contains("held.$id")
    fun clear() {
        p.edit().clear().apply()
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
            .putInt("drop",n.drop).putStringSet("rooms",n.rooms).apply()
        config.value=n
        val w=WorkManager.getInstance(context)
        val c=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        w.enqueueUniquePeriodicWork("night-floor",ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            PeriodicWorkRequestBuilder<NightWorker>(15,TimeUnit.MINUTES).setConstraints(c).build())
        report("Очікуємо перевірки Smart Life")
    }
    fun reconcile(zones:List<HeatingZone>,write:(HeatingZone,Int)->Unit) {
        val n=config.value
        val cycle=n.cycle(LocalDateTime.now(ZoneId.of("Europe/Kyiv")))
        val selected=if(cycle!=null) n.rooms else emptySet()
        val ids=selected+p.all.keys.filter { it.startsWith("held.") }.map { it.removePrefix("held.") }
        val missed=mutableListOf<String>()
        for(id in ids) {
            val key="held.$id"
            val z=zones.singleOrNull { it.id==id }
            if(z==null || z.range==null || z.target==null || !z.allows(z.target)) {
                missed.add(z?.name?:"Кімната недоступна")
                continue
            }
            val old=p.getString(key,null)?.let { JSONObject(it) }
            if(old!=null && (old.getString("name")!=z.name || old.getString("range")!=z.range.toString() ||
                z.target!=old.getInt("last"))) {
                p.edit().remove(key).putString("skip.$id",cycle).apply()
                continue
            }
            val base=old?.getInt("base")?:z.target
            if(id in selected) {
                if(p.getString("skip.$id",null)==cycle) continue
                val target=maxOf(z.range.min,base-n.drop*z.range.factor)
                if(!z.allows(target)) { missed.add(z.name); continue }
                if(target==z.target) continue
                val record=JSONObject().put("name",z.name).put("range",z.range.toString())
                    .put("base",base).put("last",target)
                check(p.edit().putString(key,record.toString()).commit())
                write(z,target)
            } else {
                if(z.target!=base) write(z,base)
                p.edit().remove(key).apply()
            }
        }
        report(when {
            missed.isNotEmpty() -> "Недоступно · "+missed.joinToString()
            pending() -> "Діє нічне зниження"
            !n.enabled -> "Вимкнено"
            cycle!=null -> "Ніч · без додаткових змін"
            else -> "Денний режим"
        })
    }
}

class NightWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val control=(applicationContext as android.app.Application).get<LightControl>()
        control.nightTick()
        Result.success()
    }
}
