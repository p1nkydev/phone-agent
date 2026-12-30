package dev.phoneagent.lab

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.koin.android.ext.android.get
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

private const val WEATHER="https://api.open-meteo.com/v1/forecast?latitude=48.9226&longitude=24.7111&current=temperature_2m&hourly=temperature_2m&forecast_hours=14&timeformat=unixtime"
private const val JOB="forecast-floor"

internal data class ComfortGoal(val name:String,val spec:String,val last:Int,val base:Int) {
    fun matches(z:HeatingZone)=name==z.name && spec==z.range.toString() && last==z.target && z.allows(base)
}

private fun JSONObject.goals()=keys().asSequence().associateWith { id ->
    val item=getJSONObject(id)
    ComfortGoal(item.getString("name"),item.getString("spec"),item.getInt("last"),item.getInt("base"))
}

internal class HeatStore(private val context:Context) {
    private val prefs=context.getSharedPreferences("heat_profiles",Context.MODE_PRIVATE)
    val history=HistoryStore(context)
    val weather=MutableStateFlow<Outlook?>(null)
    val loading=MutableStateFlow(false)
    val active=MutableStateFlow(prefs.getString("active",null))
    val goals=MutableStateFlow(JSONObject(prefs.getString("owned","{}")!!).goals())
    val notice=MutableStateFlow(prefs.getString("notice","").orEmpty())
    val supply=MutableStateFlow(prefs.getFloat("supply",45f).toDouble())
    fun setSupply(n:Double) {
        require(n in 5.0..90.0)
        prefs.edit().putFloat("supply",n.toFloat()).apply()
        supply.value=n
    }
    fun climate(id:String)=Climate(prefs.getFloat("$id.area",0f).toDouble().takeIf { it>0 },
        prefs.getFloat("$id.lag",4f).toDouble(),history.logs.value[id]?.fit,
        history.logs.value[id]?.points?.lastOrNull {
            System.currentTimeMillis()-it.time in HALF_HOUR..MAX_GAP
        }?.actual?.div(10.0))
    fun saveRoom(id:String,room:Climate) {
        require(room.lag in 1.0..12.0 && (room.area==null || room.area in .5..500.0))
        prefs.edit().putFloat("$id.area",room.area?.toFloat()?:0f).putFloat("$id.lag",room.lag.toFloat()).apply()
    }
    fun included(zone:HeatingZone,scene:Scene)=prefs.getBoolean("${zone.id}.$scene.include",scene!=Scene.SMART || !zone.initialOptIn())
    fun saveIncluded(zones:List<HeatingZone>,scene:Scene,changes:List<HeatChange>) {
        val edit=prefs.edit()
        zones.forEach { z -> edit.putBoolean("${z.id}.$scene.include",changes.any { it.zone.id==z.id }) }
        edit.apply()
    }
    fun base(zone:HeatingZone,scene:Scene):Int {
        val r=requireNotNull(zone.range)
        val id=zone.id
        val home=prefs.getInt("$id.HOME",requireNotNull(zone.target)).takeIf(r::valid)?:requireNotNull(zone.target)
        val fallback=scenarioTarget(zone,home,scene)
        return prefs.getInt("$id.$scene",fallback).takeIf(r::valid)?:fallback
    }
    fun saveBase(change:HeatChange,scene:Scene) {
        val id=change.zone.id
        val edit=prefs.edit()
        if(!prefs.contains("$id.HOME")) edit.putInt("$id.HOME",requireNotNull(change.zone.target))
        edit.putInt("$id.$scene",change.base).apply()
    }

    fun fetch():Outlook? {
        if(!loading.compareAndSet(false,true)) return weather.value
        return try {
            val c=URL(WEATHER).openConnection() as HttpsURLConnection
            c.connectTimeout=7000
            c.readTimeout=9000
            c.useCaches=false
            try {
                val data=c.inputStream.bufferedReader().use { it.readText() }
                parseWeather(JSONObject(data),System.currentTimeMillis()).also { weather.value=it }
            } finally { c.disconnect() }
        } catch(e:Exception) {
            weather.value=weather.value?.takeIf { it.fresh(System.currentTimeMillis()) }
            null
        } finally { loading.value=false }
    }

    fun report(msg:String) {
        prefs.edit().putString("notice",msg).apply()
        notice.value=msg
    }
    fun stop(msg:String="") {
        prefs.edit().remove("active").remove("owned").apply()
        goals.value=emptyMap()
        active.value=null
        WorkManager.getInstance(context).cancelUniqueWork(JOB)
        report(msg)
    }
    fun clear() {
        stop()
        history.forget()
        prefs.edit().clear().apply()
        supply.value=45.0
    }
    fun start(scene:Scene,changes:List<HeatChange>) {
        val owned=JSONObject()
        for ((z,base,p) in changes) {
            owned.put(z.id,JSONObject().put("name",z.name).put("last",p.raw)
                .put("base",base).put("spec",z.range.toString()))
        }
        prefs.edit().putString("owned",owned.toString()).putString("active",scene.name).apply()
        goals.value=owned.goals()
        active.value=scene.name
        val job=PeriodicWorkRequestBuilder<HeatingWorker>(1,TimeUnit.HOURS)
            .setInitialDelay(1,TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(JOB,ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,job)
    }
    fun automatic(scene:Scene,zones:List<HeatingZone>,forecast:Outlook):List<HeatChange> {
        val owned=JSONObject(prefs.getString("owned","{}")!!)
        val now=System.currentTimeMillis()
        require(forecast.fresh(now))
        val result=mutableListOf<HeatChange>()
        for (z in zones) {
            val item=owned.optJSONObject(z.id) ?: continue
            if(!z.online) continue
            if (item.getString("name")!=z.name || item.getString("spec")!=z.range.toString() ||
                item.getInt("last")!=z.target || z.reason.isNotBlank()) {
                owned.remove(z.id)
                continue
            }
            val base=item.getInt("base")
            val plan=suggest(z,scene,base,climate(z.id),supply.value,forecast,now)
            if(plan.raw!=z.target) result.add(HeatChange(z,base,plan))
        }
        prefs.edit().putString("owned",owned.toString()).apply()
        goals.value=owned.goals()
        if(owned.length()==0) stop("Авто вимкнено після ручних змін")
        return result
    }
    fun confirmed(changes:List<HeatChange>) {
        val owned=JSONObject(prefs.getString("owned","{}")!!)
        for ((z,base,p) in changes) {
            owned.put(z.id,JSONObject().put("name",z.name).put("last",p.raw)
                .put("base",base).put("spec",z.range.toString()))
        }
        goals.value=owned.goals()
        prefs.edit().putString("owned",owned.toString()).apply()
    }
}

class HeatingWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val control=(applicationContext as android.app.Application).get<LightControl>()
        if(control.heat.active.value!=null) {
            val forecast=control.heat.fetch()
            ensureActive()
            if(forecast!=null) control.weatherTick(forecast)
            else control.heat.report("Прогноз недоступний · температури залишено без змін")
        }
        Result.success()
    }
}
