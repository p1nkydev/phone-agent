package dev.phoneagent.lab

import android.app.*
import android.content.Intent
import android.os.IBinder
import dev.phoneagent.data.BridgeClient
import dev.phoneagent.data.UnpairedException
import dev.phoneagent.domain.SettingsRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.koin.android.ext.android.inject

internal class HomeReceiver : Service() {
    private val settings: SettingsRepository by inject()
    private val bridge: BridgeClient by inject()
    private val rock: RockControl by inject()
    private val lights: LightControl by inject()
    private val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
    private var job: Job?=null
    companion object {
        val active=MutableStateFlow(false)
        val lightEnabled=MutableStateFlow(false)
        val rockEnabled=MutableStateFlow(false)
        val label=MutableStateFlow("Дистанційне керування вимкнено")
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        when(intent?.getStringExtra("module")) {
            "lights" -> lightEnabled.value=true
            "vacuum" -> rockEnabled.value=true
        }
        if(job!=null) return START_NOT_STICKY
        val channel="personal_home"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"Керування домом",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,7,Intent(this,BridgeActivity::class.java).putExtra("home",true),PendingIntent.FLAG_IMMUTABLE)
        startForeground(81,Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Дім · Personal Agent").setContentText("Приймаю команди ChatGPT").setContentIntent(open)
            .setOngoing(true).build())
        active.value=true
        label.value="Підключення…"
        job=scope.launch {
            try {
                while(isActive && ((lightEnabled.value && lights.ui.value.paired) || (rockEnabled.value && rock.ui.value.paired))) {
                    val credentials=settings.credentials() ?: break
                    try {
                        val response=bridge.request(credentials,JSONObject().put("action","home_poll").put("lights",lightEnabled.value).put("vacuum",rockEnabled.value))
                        ensureActive()
                        label.value="Очікую команди з ChatGPT"
                        val cmd=response.optJSONObject("command")
                        if(cmd!=null) {
                            val rooms=cmd.optJSONArray("rooms")
                            val names=if(rooms==null) emptyList() else List(rooms.length()) { rooms.getString(it) }
                            val result=if(cmd.optString("kind")=="lights") {
                                if(lightEnabled.value) lights.remote(cmd,names)
                                else JSONObject().put("issue","Освітлення вимкнено в Personal Agent.")
                            } else if(rockEnabled.value) {
                                val state=rock.run(cmd.getString("operation"),names,cmd.optInt("passes",1),cmd.optInt("fan",0))
                                if(state.problem) JSONObject().put("issue",state.hint) else requireNotNull(state.snapshot).report()
                            } else JSONObject().put("issue","Керування пилососом вимкнено.")
                            bridge.request(credentials,JSONObject().put("action","home_result")
                                .put("id",cmd.getString("id")).put("report",result))
                        }
                    } catch(e: UnpairedException) { break }
                    catch(e: CancellationException) { throw e }
                    catch(e: Exception) { label.value="Немає зв’язку · повторюю" }
                    delay(12000)
                }
            } finally { if(isActive) stopSelf() }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        scope.cancel()
        lightEnabled.value=false
        rockEnabled.value=false
        active.value=false
        label.value="Дистанційне керування вимкнено"
        super.onDestroy()
    }
}
