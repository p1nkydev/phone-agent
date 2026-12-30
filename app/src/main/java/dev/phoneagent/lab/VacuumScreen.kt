package dev.phoneagent.lab

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import androidx.lifecycle.repeatOnLifecycle
import java.util.Locale
import kotlinx.coroutines.*

private val suction=listOf(101 to "Тихо",102 to "Баланс",103 to "Турбо",104 to "Максимум")
private val levels=listOf(201 to "Мало",202 to "Помірно",203 to "Багато")

@OptIn(ExperimentalLayoutApi::class,ExperimentalMaterial3Api::class)
@Composable internal fun House(rock: RockControl,activity: BridgeActivity,connect: ()->Unit) {
    val ui by rock.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun work(block: ()->Unit) { scope.launch(Dispatchers.IO) { block() } }
    val colors=MaterialTheme.colorScheme
    val type=MaterialTheme.typography
    val cloth=rock.cloth
    val interval by cloth.interval.collectAsStateWithLifecycle()
    val monitor by cloth.state.collectAsStateWithLifecycle()
    val starting by cloth.starting.collectAsStateWithLifecycle()
    val warning by cloth.warning.collectAsStateWithLifecycle()
    val snap=ui.snapshot
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var fan by rememberSaveable { mutableIntStateOf(rock.lastFan) }
    var passes by rememberSaveable { mutableIntStateOf(rock.lastPasses) }
    var wet by rememberSaveable { mutableStateOf(rock.lastWet) }
    var flow by rememberSaveable { mutableIntStateOf(rock.lastFlow) }
    var options by remember { mutableStateOf(false) }
    val rooms=snap?.rooms.orEmpty()
    val names=rooms.map { it.name }
    val valid=selected.isNotEmpty() && selected.all { name -> names.count { it==name }==1 }
    LaunchedEffect(rooms) { if(snap!=null && !valid) selected=arrayListOf() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if(ui.paired && !ui.busy && System.currentTimeMillis()-(snap?.at ?: 0L)>10000) work { rock.run() }
    }
    LaunchedEffect(ui.paired,activity) {
        if(ui.paired) activity.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while(isActive) {
                delay(15000)
                val current=rock.ui.value
                val last=current.snapshot ?: continue
                if(cloth.state.value==null && !current.busy && !current.problem && last.state !in listOf(3,8) &&
                    System.currentTimeMillis()-last.at>=14000) withContext(Dispatchers.IO) { rock.run() }
            }
        }
    }
    if(!ui.paired) {
        Button(connect,Modifier.fillMaxWidth()) { Text("Підключити Roborock") }
        return
    }
    val idle=snap!=null && !snap.paused && snap.state in listOf(3,8)
    val mop=snap?.mop ?: MopStatus()
    val modeReady=!wet || mop.ready
    fun action(command:String) { work { rock.run(command) } }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            RefreshRooms("Roborock S5 Max",snap?.at?:0L,ui.busy,!ui.busy,{ action("status") }) {
                RobotStatsButton(rock,!ui.busy && monitor==null && !starting)
                if(ui.problem || snap==null && !ui.busy) {
                    Text(ui.hint.ifBlank { "Немає актуальних даних" },color=colors.error)
                    OutlinedButton({action("status")},enabled=!ui.busy) { Text("Оновити стан") }
                }
                if(snap==null) return@RefreshRooms
                Surface(shape=RoundedCornerShape(24.dp),color=colors.primaryContainer,
                    contentColor=colors.onPrimaryContainer,modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                Text(snap.title,style=type.headlineSmall,fontWeight=FontWeight.Bold)
                                Text("Заряд · ${snap.battery}%",style=type.labelLarge)
                                LinearProgressIndicator(progress={snap.battery/100f},modifier=Modifier.fillMaxWidth(.8f))
                            }
                            RobotArt()
                        }
                        if(snap.state in listOf(5,10,17,18)) {
                            Text(String.format(Locale.forLanguageTag("uk"),"%.1f м²   ·   %d хв",snap.area,snap.seconds/60),
                                style=type.titleMedium)
                            Text(when {
                                mop.bracket==false || mop.flow==200 -> "Без подачі води"
                                mop.ready && (mop.flow?:0) in 201..203 -> "Подача води · "+levels.first { it.first==mop.flow }.second
                                else -> "Режим води не підтверджено"
                            },style=type.bodyMedium)
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Бак · "+attachment(mop.tank),style=type.bodyMedium)
                                Text("Тримач швабри · "+attachment(mop.bracket),style=type.bodyMedium)
                            }
                            IconButton({action("status")},enabled=!ui.busy) { Icon(Icons.Default.Refresh,"Перевірити бак і тримач") }
                        }
                    }
                }
                monitor?.let { m ->
                    Text(when {
                        m.due -> "Промий серветку, поверни тримач і продовж прибирання."
                        else -> "До промивання ≈ ${kotlin.math.ceil(m.interval+m.baseline-m.last).toInt()} м²"
                    },style=type.titleSmall,color=colors.primary)
                    if(snap.paused) Button({work { rock.continueWet() }},Modifier.fillMaxWidth(),enabled=!ui.busy) {
                        Text(if(m.due) "Серветка готова · Продовжити" else "Продовжити")
                    }
                }
                if(!idle) {
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(!snap.paused) Button({action("pause")},enabled=!ui.busy) {Text("Пауза")}
                        OutlinedButton({action("stop")},enabled=!ui.busy) {Text("Стоп")}
                        if(snap.state!=6) OutlinedButton({action("dock")},enabled=!ui.busy) {Text("На базу")}
                    }
                    return@RefreshRooms
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),modifier=Modifier.height(IntrinsicSize.Min)) {
                    listOf(false,true).forEach { water ->
                        val chosen=water==wet
                        Surface(onClick={wet=water},enabled=!ui.busy,shape=RoundedCornerShape(18.dp),
                            color=if(chosen) colors.primary else colors.surface,
                            modifier=Modifier.weight(1f).fillMaxHeight().semantics { this.selected=chosen }) {
                            Row(Modifier.padding(horizontal=10.dp,vertical=16.dp),verticalAlignment=Alignment.CenterVertically,
                                horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                                if(water) DropMark() else Icon(Icons.Default.Star,null,Modifier.size(18.dp))
                                Text(if(water) "З миттям" else "Сухе",style=type.titleSmall,fontWeight=FontWeight.Bold)
                            }
                        }
                    }
                }
                androidx.compose.animation.AnimatedContent(targetState=wet,label="Параметри миття") { washing ->
                    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(washing) {
                            Text(if(interval>0) "Автопауза й нагадування · кожні $interval м²" else "Автопауза вимкнена",style=type.labelLarge)
                            if(warning.isNotBlank() && interval>0) {
                                Text(warning,color=colors.error)
                                TextButton({cloth.settings()}) {Text("Налаштувати сповіщення")}
                            }
                            if(!mop.ready) {
                                Text(requireNotNull(mop.issue)+" й онови стан.",style=type.bodyMedium,color=colors.error)
                                OutlinedButton({action("status")},enabled=!ui.busy) {Text("Перевірити ще раз")}
                            } else {
                                Text("Подача води",style=type.titleSmall)
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                    levels.forEach { (value,label) ->
                                        FilterChip(flow==value,{flow=value},{Text(label)},enabled=!ui.busy)
                                    }
                                }
                                Text("Пилососитиме й митиме. Перевір воду та серветку перед стартом.",style=type.bodySmall)
                            }
                        } else if(mop.bracket!=false) {
                            Text("Подачу води буде вимкнено. Для повністю сухого прибирання зніми тримач із серветкою.",style=type.bodySmall)
                        }
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Кімнати",Modifier.weight(1f),style=type.titleMedium,fontWeight=FontWeight.SemiBold)
                    if(names.isNotEmpty()) TextButton({ selected=if(selected.size==names.size) arrayListOf() else ArrayList(names) },
                        enabled=!ui.busy) { Text(if(selected.size==names.size) "Скинути" else "Вибрати всі") }
                }
                if(names.isEmpty()) Text("Немає підписаних кімнат. Перевір карту в Roborock.")
                RoomGrid(names,{roomSurface(it,it in selected)},tileModifier={ name ->
                    Modifier.fillMaxSize().clickable(enabled=!ui.busy) {
                        selected=ArrayList(if(name in selected) selected-name else selected+name)
                    }.semantics { this.selected=name in selected }
                }) { name ->
                    val picked=name in selected
                    Row(Modifier.fillMaxWidth().heightIn(min=32.dp),verticalAlignment=Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { RoomName(name,true) }
                        if(picked) Icon(Icons.Default.Check,null,Modifier.size(18.dp),tint=roomAccent(name))
                    }
                }
                if(snap.state==3) TextButton({action("dock")},enabled=!ui.busy) {Text("Повернути на базу")}
            }
        }
        if(idle) {
            val power=suction.first { it.first==fan }.second
            TextButton({options=true},enabled=!ui.busy,modifier=Modifier.fillMaxWidth()) {
                Text("Потужність · $power   ×$passes",Modifier.weight(1f))
                Icon(Icons.Default.Edit,"Налаштувати потужність і проходи",Modifier.size(18.dp))
            }
            Button(onClick={
                val chosen=selected.toList()
                val count=passes
                val strength=fan
                val water=if(wet) flow else 200
                if(wet && interval>0) activity.notifications {
                    cloth.launch(WetStart(chosen,count,strength,rooms,water))
                } else work { rock.run("clean",chosen,count,strength,rooms,water) }
            },enabled=valid && monitor==null && !starting && !ui.busy && !ui.problem && snap?.error==0 && modeReady,
                modifier=Modifier.fillMaxWidth().padding(bottom=8.dp).heightIn(min=54.dp)) {
                Text(when {
                    ui.busy || starting -> "Перевіряю…"
                    ui.problem -> "Онови стан робота"
                    !modeReady -> "Перевір комплект для миття"
                    !valid -> "Вибери кімнати"
                    else -> (if(wet) "Пилососити й мити" else "Пилососити")+" · "+selected.size
                })
            }
        }
    }
    if(options && idle) ModalBottomSheet(onDismissRequest={options=false}) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("Потужність",style=type.titleLarge)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                suction.forEach { (value,label) -> FilterChip(fan==value,{fan=value},{Text(label)}) }
            }
            Text("Проходи",style=type.titleMedium)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                (1..3).forEach { n -> FilterChip(passes==n,{passes=n},{Text("$n×")}) }
            }
            Text("Потужність і подача води можуть зберегтися в Roborock після прибирання.",style=type.bodySmall)
            Button({options=false},Modifier.fillMaxWidth()) { Text("Готово") }
        }
    }
}

private fun attachment(value:Boolean?)=when(value) {
    true -> "встановлено"
    false -> "знято"
    null -> "невідомо"
}

@Composable private fun DropMark() {
    val ink=LocalContentColor.current
    Canvas(Modifier.size(18.dp)) {
        val d=size.width
        drawPath(Path().apply {
            moveTo(d*.5f,0f)
            cubicTo(.43f*d,.15f*d,.12f*d,.4f*d,.12f*d,.61f*d)
            cubicTo(.12f*d,1.1f*d,.88f*d,1.1f*d,.88f*d,.61f*d)
            cubicTo(.88f*d,.4f*d,.57f*d,.15f*d,.5f*d,0f)
        },ink)
    }
}
