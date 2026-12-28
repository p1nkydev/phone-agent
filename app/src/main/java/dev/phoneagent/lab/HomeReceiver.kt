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
    private val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
    private var job: Job?=null
    companion object {
        val active=MutableStateFlow(false)
        val label=MutableStateFlow("Дистанційне керування вимкнено")
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        if(job!=null) return START_NOT_STICKY
        val channel="personal_home"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"Керування домом",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,7,Intent(this,BridgeActivity::class.java).putExtra("home",true),PendingIntent.FLAG_IMMUTABLE)
        startForeground(81,Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Дім · Roborock").setContentText("Приймаю команди ChatGPT").setContentIntent(open)
            .setOngoing(true).build())
        active.value=true
        label.value="Підключення…"
        job=scope.launch {
            try {
                while(isActive && rock.ui.value.paired) {
                    val credentials=settings.credentials() ?: break
                    try {
                        val response=bridge.request(credentials,JSONObject().put("action","home_poll"))
                        ensureActive()
                        label.value="Очікую команди з ChatGPT"
                        val cmd=response.optJSONObject("command")
                        if(cmd!=null) {
                            val rooms=cmd.optJSONArray("rooms")
                            val names=if(rooms==null) emptyList() else List(rooms.length()) { rooms.getString(it) }
                            val state=rock.run(cmd.getString("operation"),names,cmd.optInt("passes",1),cmd.optInt("fan",0))
                            val result=if(state.problem) JSONObject().put("issue",state.hint) else requireNotNull(state.snapshot).report()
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
        active.value=false
        label.value="Дистанційне керування вимкнено"
        super.onDestroy()
    }
}
