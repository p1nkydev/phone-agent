package dev.phoneagent.lab

import android.content.Context
import androidx.work.*
import java.time.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*
import org.koin.android.ext.android.get

internal val homeZone=ZoneId.of("Europe/Kyiv")
internal fun homeDay(ms:Long)=Instant.ofEpochMilli(ms).atZone(homeZone).toLocalDate()
internal fun firstDay(days:Int)=LocalDate.now(homeZone).minusDays(days-1L)

internal data class LightDay(val known:Long=0,val lit:Long=0,val white:Long=0,val weighted:Long=0) {
    operator fun plus(b:LightDay)=LightDay(known+b.known,lit+b.lit,white+b.white,weighted+b.weighted)
}

internal data class LampTrace(val days:Map<Long,LightDay> = emptyMap(),val at:Long=0,val power:Boolean?=null,val level:Int?=null) {
    fun add(now:Long,lamp:Lamp?):LampTrace {
        val valid=lamp?.takeIf { it.online && !it.conflict && !it.unknown }
        val next=valid?.on
        val brightness=valid?.level?.takeIf { valid.mode=="white" && it in 0..1000 }
        val today=homeDay(now).toEpochDay()
        val result=days.filterKeys { it in today-364..today }.toMutableMap()
        // Only bridge consecutive trustworthy readings. Split changes at the midpoint.
        if(at>0 && now-at in 1L..3600000L && power!=null && next!=null) {
            fun addPart(start:Long,end:Long,on:Boolean,b:Int?) {
                var t=start
                while(t<end) {
                    val day=homeDay(t)
                    val until=minOf(end,day.plusDays(1).atStartOfDay(homeZone).toInstant().toEpochMilli())
                    val n=until-t
                    val w=if(on && b!=null) n else 0L
                    val key=day.toEpochDay()
                    result[key]=(result[key] ?: LightDay())+LightDay(n,if(on) n else 0L,w,w*(b?:0))
                    t=until
                }
            }
            val mid=at+(now-at)/2
            addPart(at,mid,power,level)
            addPart(mid,now,next,brightness)
        }
        return LampTrace(result,now,next,brightness)
    }
    fun encode()=JSONArray().put(at).put(power).put(level).put(JSONArray().also { rows ->
        days.forEach { (k,d) -> rows.put(JSONArray(listOf(k,d.known,d.lit,d.white,d.weighted))) }
    }).toString()
    companion object {
        fun decode(raw:String):LampTrace {
            val a=JSONArray(raw)
            val rows=a.getJSONArray(3)
            val days=buildMap {
                for(i in 0 until rows.length()) {
                    val r=rows.getJSONArray(i)
                    put(r.getLong(0),LightDay(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4)))
                }
            }
            return LampTrace(days,a.getLong(0),if(a.isNull(1)) null else a.getBoolean(1),if(a.isNull(2)) null else a.getInt(2))
        }
    }
}

private const val lightJob="lamp-usage"
internal class LightUsage(private val context:Context) {
    private val prefs=context.getSharedPreferences("lamp_days",Context.MODE_PRIVATE)
    val enabled=MutableStateFlow(prefs.getBoolean("enabled",true))
    val traces=MutableStateFlow<Map<String,LampTrace>>(emptyMap())
    private var loaded=false
    fun schedule() {
        if(!enabled.value) return
        val task=PeriodicWorkRequestBuilder<LampWorker>(30,TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(30,TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(lightJob,ExistingPeriodicWorkPolicy.KEEP,task)
    }
    @Synchronized fun load() {
        if(loaded) return
        traces.value=prefs.all.mapNotNull { (k,v) ->
            if(k.startsWith("id.") && v is String) runCatching { k.drop(3) to LampTrace.decode(v) }.getOrNull() else null
        }.toMap()
        loaded=true
    }
    @Synchronized fun record(lamps:List<Lamp>) {
        if(!enabled.value) return
        load()
        val now=System.currentTimeMillis()
        val current=lamps.associateBy { it.id }
        val before=traces.value
        val after=(current.keys+before.keys).take(24).associateWith { id ->
            (before[id] ?: LampTrace()).add(now,current[id])
        }
        val edit=prefs.edit()
        (before.keys-after.keys).forEach { edit.remove("id."+it) }
        after.forEach { (id,t) -> edit.putString("id."+id,t.encode()) }
        edit.apply()
        traces.value=after
    }
    @Synchronized fun setEnabled(on:Boolean) {
        if(!on) record(emptyList())
        enabled.value=on
        prefs.edit().putBoolean("enabled",on).apply()
        if(on) schedule() else WorkManager.getInstance(context).cancelUniqueWork(lightJob)
    }
    @Synchronized fun erase() {
        prefs.edit().clear().putBoolean("enabled",enabled.value).apply()
        traces.value=emptyMap()
        loaded=true
    }
    @Synchronized fun clear() {
        WorkManager.getInstance(context).cancelUniqueWork(lightJob)
        erase()
    }
}

class LampWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        (applicationContext as android.app.Application).get<LightControl>().sampleLights()
        Result.success()
    }
}
