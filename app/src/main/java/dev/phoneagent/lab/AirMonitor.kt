package dev.phoneagent.lab

import android.app.*
import android.content.Context
import android.content.Intent
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.koin.android.ext.android.get

internal const val PAUSE_MS=15*60_000L
internal data class Reading(val time:Long,val temp:Double)
internal class DraftDetector {
    private val recent=mutableListOf<Reading>()
    fun sample(now:Long,temp:Double):Boolean {
        if(!temp.isFinite() || temp !in 5.0..40.0) { recent.clear();return false }
        if(recent.lastOrNull()?.let { now-it.time !in 1L..150_000L }==true) recent.clear()
        recent.removeAll { now-it.time>300_000L }
        val drop=recent.any { now-it.time>=30_000L && it.temp-temp>=1.0 }
        recent.add(Reading(now,temp))
        if(drop) recent.clear()
        return drop
    }
}

internal fun ventTarget(range:TempRange,actual:Double,target:Int):Int? {
    // Round upwards so the temporary target never dips below 16 °C.
    val limit=maxOf(16.0,actual-3.0)
    val steps=kotlin.math.ceil((limit*range.factor-range.min)/range.step).toInt().coerceAtLeast(0)
    return (range.min+steps*range.step).takeIf { range.valid(it) && it<target && range.degrees(it)<actual }
}

internal data class Pause(val name:String,val spec:String,val original:Int,val temporary:Int,val until:Long) {
    fun matches(z:HeatingZone)=z.name==name && z.range.toString()==spec && z.target==temporary
}

internal class AirMonitor(private val context:Context) {
    private val prefs=context.getSharedPreferences("ventilation",0)
    val rooms=MutableStateFlow(prefs.getStringSet("rooms",emptySet())!!.toSet())
    val pauses=MutableStateFlow(prefs.all.keys.filter { it.startsWith("hold.") }.associate {
        val v=JSONObject(prefs.getString(it,null)!!)
        it.removePrefix("hold.") to Pause(v.getString("name"),v.getString("spec"),v.getInt("base"),v.getInt("temp"),v.getLong("until"))
    })
    val running=MutableStateFlow(false)
    val message=MutableStateFlow("")
    private val detectors=mutableMapOf<String,DraftDetector>()
    fun select(ids:Set<String>) {
        prefs.edit().putStringSet("rooms",ids).apply()
        rooms.value=ids
        if(ids.isNotEmpty() || pauses.value.isNotEmpty()) {
            try { context.startForegroundService(Intent(context,AirService::class.java)) }
            catch(e:Exception) { message.value="Не вдалося запустити спостереження. Спробуй ще раз." }
        }
    }
    fun clear() {
        detectors.clear()
        prefs.edit().clear().apply()
        rooms.value=emptySet()
        pauses.value=emptyMap()
        context.stopService(Intent(context,AirService::class.java))
    }
    private fun release(id:String) {
        prefs.edit().remove("hold.$id").putLong("cool.$id",System.currentTimeMillis()+PAUSE_MS).apply()
        pauses.value=pauses.value-id
        detectors.remove(id)
    }
    private fun hold(id:String,p:Pause) {
        val v=JSONObject().put("name",p.name).put("spec",p.spec).put("base",p.original)
            .put("temp",p.temporary).put("until",p.until)
        check(prefs.edit().putString("hold.$id",v.toString()).commit())
        pauses.value=pauses.value+(id to p)
        val restore=OneTimeWorkRequestBuilder<AirRestoreWorker>().setInitialDelay(PAUSE_MS,TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueue(restore).result.get()
    }
    fun process(zones:List<HeatingZone>,restoreOnly:Boolean,away:Set<String>,write:(HeatingZone,Int)->Unit) {
        val now=System.currentTimeMillis()
        detectors.keys.retainAll(rooms.value)
        val missed=mutableListOf<String>()
        for(z in zones) {
            val id=z.id
            val p=pauses.value[id]
            if(p==null && (restoreOnly || id !in rooms.value || id in away)) continue
            val range=z.range
            val actual=z.current
            val target=z.target
            if(range==null || target==null || actual==null || !z.allows(target)) {
                detectors.remove(id)
                missed.add(z.name)
                continue
            }
            if(p!=null) {
                if(!p.matches(z)) {
                    if(target!=p.original || now>=p.until || id !in rooms.value) release(id)
                    continue
                }
                if(now>=p.until || id !in rooms.value || actual<=16.0 || id in away) {
                    write(z,p.original)
                    release(id)
                }
            } else if(now>=prefs.getLong("cool.$id",0L) && detectors.getOrPut(id){ DraftDetector() }.sample(now,actual)) {
                val lower=ventTarget(range,actual,target) ?: continue
                if(id !in rooms.value) continue
                hold(id,Pause(z.name,range.toString(),target,lower,now+PAUSE_MS))
                write(z,lower)
            }
        }
        val absent=(rooms.value+pauses.value.keys)-zones.map { it.id }.toSet()
        message.value=when {
            absent.isNotEmpty() -> "Частина термостатів недоступна"
            missed.isNotEmpty() -> "Перевір режим або зв’язок · "+missed.joinToString()
            else -> ""
        }
    }
}

internal class AirService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val control by lazy { application.get<LightControl>() }
    private var job:Job?=null
    override fun onBind(intent:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val nm=getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("vent","Провітрювання",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,93,Intent(this,BridgeActivity::class.java).putExtra("home",true),PendingIntent.FLAG_IMMUTABLE)
        fun notice(text:String)=Notification.Builder(this,"vent").setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Провітрювання · Тепла підлога").setContentText(text).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(true).build()
        startForeground(93,notice("Перевіряю температуру"))
        val air=control.air
        air.running.value=true
        job?.cancel()
        job=scope.launch {
            while(isActive && (air.rooms.value.isNotEmpty() || air.pauses.value.isNotEmpty())) {
                control.airTick(false)
                ensureActive()
                val text=air.message.value.ifBlank {
                    if(air.pauses.value.isEmpty()) "Стежу за температурою · кімнат ${air.rooms.value.size}"
                    else "Пауза · "+air.pauses.value.values.joinToString { it.name }
                }
                runCatching { nm.notify(93,notice(text)) }
                delay(60_000)
            }
            if(isActive) stopSelf(startId)
        }
        return START_STICKY
    }
    override fun onDestroy() {
        scope.cancel()
        control.air.running.value=false
        super.onDestroy()
    }
}

class AirRestoreWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val control=(applicationContext as Application).get<LightControl>()
        control.airTick(true)
        if(control.air.pauses.value.isEmpty()) Result.success() else Result.retry()
    }
}
