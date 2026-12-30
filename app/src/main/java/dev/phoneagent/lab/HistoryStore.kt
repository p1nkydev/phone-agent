package dev.phoneagent.lab

import android.content.Context
import android.util.AtomicFile
import androidx.work.*
import java.io.*
import kotlin.math.roundToInt
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.android.ext.android.get

private const val SAMPLE_JOB="floor-observations"

internal class HistoryStore(private val context:Context) {
    private val file=AtomicFile(File(context.noBackupFilesDir,"floor-reaction-v1.bin"))
    private val prefs=context.getSharedPreferences("heat_profiles",Context.MODE_PRIVATE)
    val enabled=MutableStateFlow(prefs.getBoolean("learn",true))
    val logs=MutableStateFlow<Map<String,ThermalLog>>(emptyMap())
    val problem=MutableStateFlow("")
    private var loaded=false
    private var scheduled=false

    @Synchronized fun schedule() {
        if(scheduled || !enabled.value) return
        val job=PeriodicWorkRequestBuilder<ObservationWorker>(30,TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(30,TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(SAMPLE_JOB,ExistingPeriodicWorkPolicy.KEEP,job)
        scheduled=true
    }
    @Synchronized fun reset(on:Boolean) {
        enabled.value=on
        prefs.edit().putBoolean("learn",on).apply()
        if(!on) {
            WorkManager.getInstance(context).cancelUniqueWork(SAMPLE_JOB)
            scheduled=false
        }
        file.delete()
        logs.value=emptyMap()
        problem.value=""
        loaded=true
        if(on) schedule()
    }
    @Synchronized fun forget() {
        reset(false)
        prefs.edit().remove("learn").apply()
        enabled.value=true
    }
    @Synchronized fun record(zones:List<HeatingZone>,supply:Double,goals:Map<String,ComfortGoal> = emptyMap()) {
        if(!enabled.value) return
        val now=System.currentTimeMillis()
        if(!loaded) {
            logs.value=runCatching { DataInputStream(file.openRead().buffered()).use { readLogs(it,now) } }
                .getOrDefault(emptyMap())
            loaded=true
        }
        val samples=zones.filter { it.id.length<=128 }.associate { z ->
            val goal=goals[z.id]?.takeIf { it.matches(z) }
            z.id to z.sample(now,supply)?.let { sample ->
                sample.copy(comfort=goal?.let { (requireNotNull(z.range).degrees(it.base)*10).roundToInt() } ?: sample.goal,
                    forecast=goal!=null)
            }
        }
        val next=linkedMapOf<String,ThermalLog>()
        for(id in samples.keys+logs.value.keys) {
            val points=window(logs.value[id]?.points.orEmpty(),now,samples[id])
            if(points.isNotEmpty()) next[id]=ThermalLog(points)
            if(next.size==MAX_ROOMS) break
        }
        logs.value=next
        try {
            val stream=file.startWrite()
            try {
                val data=DataOutputStream(stream.buffered())
                writeLogs(data,next)
                data.flush()
                file.finishWrite(stream)
                problem.value=""
            } catch(e:Exception) {
                file.failWrite(stream)
                throw e
            }
        } catch(e:Exception) { problem.value="Не вдалося зберегти історію" }
    }
}

class ObservationWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params) {
    override suspend fun doWork():Result=withContext(Dispatchers.IO) {
        val control=(applicationContext as android.app.Application).get<LightControl>()
        control.observeFloors()
        Result.success()
    }
}
