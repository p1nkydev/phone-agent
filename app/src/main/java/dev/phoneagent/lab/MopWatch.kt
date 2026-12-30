package dev.phoneagent.lab

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.android.ext.android.inject
import kotlin.math.roundToInt

private const val WATCH="wet_progress"
private const val RINSE="wet_rinse"
private const val ALERT=94
private const val MAX_RUN=10800000L

internal class RinseReminder {
    private var first:Long?=null
    private var repeated=false
    fun shouldNotify(due:Boolean,now:Long):Boolean {
        if(!due) { first=null; repeated=false; return false }
        val sent=first
        if(sent==null) { first=now;return true }
        if(!repeated && now-sent>=120000L) { repeated=true;return true }
        return false
    }
}

internal enum class ClothStep { TRACK, PAUSE, WAIT, END }

internal data class ClothSession(val interval:Int,val water:Int,val start:Long,val baseline:Double=0.0,
    val last:Double=0.0,val seconds:Int=0,val paused:Boolean=false,val due:Boolean=false) {
    fun check(s:Snapshot):ClothStep=when {
        s.error!=0 || s.at-start !in 0L..MAX_RUN || s.seconds<seconds || s.area+.05<last -> ClothStep.END
        s.paused -> ClothStep.WAIT
        s.state !in listOf(5,18) || !s.mop.ready || s.mop.flow!=water -> ClothStep.END
        paused && due -> ClothStep.TRACK
        s.area-baseline>=interval -> ClothStep.PAUSE
        else -> ClothStep.TRACK
    }
    fun advance(s:Snapshot):ClothSession? {
        val step=check(s)
        if(step==ClothStep.END) return null
        val waiting=step==ClothStep.WAIT
        return copy(last=s.area,seconds=s.seconds,paused=waiting,
            due=waiting && (due || s.area-baseline>=interval),
            baseline=if(paused && due && !waiting) s.area else baseline)
    }
}

internal data class WetStart(val names:List<String>,val passes:Int,val fan:Int,val rooms:List<Zone>,val water:Int)

internal fun rinseArea(saved:Int)=saved.takeIf { it in 0..15 } ?: 6

internal class ClothMonitor(private val context:Context) {
    private val prefs=context.getSharedPreferences("mop_breaks",Context.MODE_PRIVATE)
    val interval=MutableStateFlow(rinseArea(prefs.getInt("area",6)))
    val state=MutableStateFlow<ClothSession?>(null)
    val starting=MutableStateFlow(false)
    val warning=MutableStateFlow("")
    private val manager=context.getSystemService(NotificationManager::class.java)
    private var pending:WetStart?=null
    fun configure(value:Int) {
        require(value==0 || value in 1..15)
        interval.value=value
        prefs.edit().putInt("area",value).apply()
    }
    fun channels() {
        manager.createNotificationChannel(NotificationChannel(WATCH,"Хід миття",NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(RINSE,"Промити серветку",NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true)
            vibrationPattern=longArrayOf(0,400,160,400,160,700)
        })
    }
    fun allowed():Boolean {
        val ch=manager.getNotificationChannel(RINSE) ?: return false
        return manager.areNotificationsEnabled() && ch.importance>=NotificationManager.IMPORTANCE_DEFAULT && ch.sound!=null
    }
    fun settings() {
        channels()
        context.startActivity(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName)
            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,RINSE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    @Synchronized fun launch(request:WetStart) {
        if(starting.value || state.value!=null) return
        channels()
        if(!allowed()) {
            warning.value="Дозволь звукові сповіщення про серветку. Прибирання не запущено."
            return
        }
        warning.value=""
        pending=request
        starting.value=true
        try { context.startForegroundService(Intent(context,MopWatch::class.java)) }
        catch(e:Exception) { end();warning.value="Не вдалося почати фоновий нагляд. Запусти з відкритого застосунку." }
    }
    @Synchronized fun take():WetStart?=pending.also { pending=null }
    @Synchronized fun begin(water:Int) {
        state.value=ClothSession(interval.value,water,System.currentTimeMillis())
        starting.value=false
    }
    @Synchronized fun accept(previous:ClothSession,s:Snapshot) {
        if(state.value!=previous) return
        val next=previous.advance(s)
        if(next==null) {
            end()
            if(s.state !in listOf(3,6,8)) alert("Автопаузи вимкнено","Перевір стан робота та комплект для миття.")
        } else {
            state.value=next
            if(!next.due) manager.cancel(ALERT)
        }
    }
    @Synchronized fun end() {
        state.value=null
        starting.value=false
        pending=null
        manager.cancel(ALERT)
    }
    fun note(title:String,text:String,urgent:Boolean):Notification {
        val intent=Intent(context,BridgeActivity::class.java).putExtra("home",true).putExtra("open_robot",true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return Notification.Builder(context,if(urgent) RINSE else WATCH)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentIntent(PendingIntent.getActivity(context,ALERT,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(if(urgent) Notification.CATEGORY_REMINDER else Notification.CATEGORY_SERVICE)
            .setOngoing(!urgent).setAutoCancel(urgent).setOnlyAlertOnce(!urgent).build()
    }
    fun alert(title:String,text:String) { manager.notify(ALERT,note(title,text,true)) }
}

internal class MopWatch:Service() {
    private val rock:RockControl by inject()
    private val scope=CoroutineScope(Dispatchers.IO+SupervisorJob())
    private var job:Job?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        val monitor=rock.cloth
        monitor.channels()
        startForeground(93,monitor.note("Roborock · миття","Перевіряю стан робота",false))
        job?.cancel()
        job=scope.launch {
            val lock=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"personal:mop")
            try {
                val request=monitor.take() ?: return@launch
                if(!monitor.allowed()) { monitor.end(); monitor.warning.value="Увімкни звук нагадувань."; return@launch }
                lock.acquire(MAX_RUN)
                val result=rock.run("clean",request.names,request.passes,request.fan,request.rooms,request.water)
                if(result.problem) {
                    monitor.end()
                    monitor.alert("Перевір Roborock","Автопауза не активна. "+result.hint)
                    return@launch
                }
                ensureActive()
                monitor.begin(request.water)
                var failures=0
                val reminder=RinseReminder()
                while(isActive) {
                    val old=monitor.state.value ?: break
                    if(System.currentTimeMillis()-old.start>MAX_RUN || !monitor.allowed()) {
                        monitor.end()
                        monitor.warning.value="Нагляд завершено. Перевір прибирання вручну."
                        monitor.alert("Roborock",monitor.warning.value)
                        break
                    }
                    try {
                        rock.inspectCloth()
                        failures=0
                    } catch(e:Exception) {
                        ensureActive()
                        failures++
                        if(failures>=3) monitor.end()
                        if(failures==1 || failures>=3) monitor.alert("Перевір Roborock",
                            if(failures>=3) "Зв’язок втрачено. Автопаузи вимкнено." else "Не вдалося підтвердити стан. Перевір робот.")
                        delay(12000)
                        continue
                    }
                    val current=monitor.state.value ?: break
                    val now=System.currentTimeMillis()
                    if(reminder.shouldNotify(current.due,now)) {
                        monitor.alert("Roborock на паузі · ${current.last.toInt()} м²","Промий або заміни серветку. Встанови тримач і натисни «Продовжити».")
                    }
                    val label=when {
                        current.due -> "Чекаю на заміну серветки"
                        current.paused -> "На паузі"
                        else -> "До промивання ≈ ${kotlin.math.ceil(current.interval+current.baseline-current.last).toInt()} м²"
                    }
                    getSystemService(NotificationManager::class.java).notify(93,monitor.note("Roborock · миття",label,false))
                    delay(if(!current.paused && current.interval+current.baseline-current.last<=0.6) 6000L else 20000L)
                }
            } catch(e:CancellationException) {
                throw e
            } catch(e:Exception) {
                monitor.end()
                monitor.warning.value="Не вдалося запустити нагляд. Перевір Roborock."
                runCatching { monitor.alert("Roborock",monitor.warning.value) }
            } finally {
                if(lock.isHeld) lock.release()
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        scope.cancel()
        if(rock.cloth.state.value!=null || rock.cloth.starting.value) rock.cloth.end()
        super.onDestroy()
    }
}

@Composable internal fun MopPreferences(rock:RockControl,activity:BridgeActivity) {
    val cloth=rock.cloth
    val interval by cloth.interval.collectAsState()
    val running by cloth.state.collectAsState()
    val starting by cloth.starting.collectAsState()
    val editable=running==null && !starting
    var draft by remember(interval) { mutableFloatStateOf(interval.toFloat()) }
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Пауза для серветки",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            Switch(interval>0,{cloth.configure(if(it) 6 else 0)},enabled=editable)
        }
        if(interval>0) {
            Text("Кожні ${draft.roundToInt()} м²",style=MaterialTheme.typography.titleLarge)
            Slider(draft,{draft=it},enabled=editable,valueRange=1f..15f,steps=13,
                onValueChangeFinished={cloth.configure(draft.roundToInt())})
            Text("Тільки для миття, запущеного тут. Робот чекатиме на тебе. Якщо пауза триває, нагадаємо ще раз через 2 хв.",style=MaterialTheme.typography.bodySmall)
            OutlinedButton({
                activity.notifications {
                    cloth.channels()
                    if(cloth.allowed()) cloth.alert("Тест · Roborock","Так звучить нагадування про серветку. Робот не запускався.")
                    else cloth.settings()
                }
            },enabled=editable) { Text("Перевірити сповіщення") }
            TextButton({cloth.settings()}) { Text("Звук і вібрація") }
        }
    }
}
