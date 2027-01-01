package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import kotlinx.coroutines.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight

@Composable internal fun FloorScreen(control:LightControl,settings:()->Unit) {
    val account by control.ui.collectAsStateWithLifecycle()
    val state by control.floors.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    var saving by remember { mutableStateOf<String?>(null) }
    fun refresh(zone:HeatingZone?=null,raw:Int?=null) {
        if (state.busy || saving!=null) return
        if(zone==null) scope.launch(Dispatchers.IO) { control.heat.fetch() }
        saving=zone?.id
        scope.launch {
            try { withContext(Dispatchers.IO) { control.loadFloors(zone,raw) } }
            finally { saving=null }
        }
    }
    if (!account.paired) {
        Button(settings,Modifier.fillMaxWidth()) { Text("Підключити Smart Life") }
        return
    }
    LaunchedEffect(control) {
        if(state.at>0 && System.currentTimeMillis()-state.at<=30000) withContext(Dispatchers.IO) { control.heat.fetch() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (System.currentTimeMillis()-state.at>30000) refresh()
    }
    val pauses by control.air.pauses.collectAsStateWithLifecycle()
    val batch by control.applying.collectAsStateWithLifecycle()
    RefreshRooms("Тепла підлога",state.at,state.busy && saving==null && !batch,!state.busy && saving==null,{refresh()}) {
        HeatPanel(control,state,saving==null)
        if (!state.failed && state.message.isNotBlank()) Text(state.message,color=MaterialTheme.colorScheme.primary,modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
        if (state.failed) {
            Text(state.message,color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
            OutlinedButton({refresh()},enabled=!state.busy) { Text("Повторити") }
        }
        if (!state.busy && state.zones.isEmpty() && !state.failed)
            Text("Не знайдено термостатів. Перевір доступ до нових пристроїв у Smart Life.")
        state.zones.forEach { zone ->
            key(zone.id) {
                FloorCard(control.heat,zone,pauses[zone.id],saving==zone.id,!state.busy && saving==null && !state.failed) { refresh(zone,it) }
            }
        }
    }
}

@Composable private fun FloorCard(heat:HeatStore,zone:HeatingZone,pause:Pause?,saving:Boolean,canSave:Boolean,apply:(Int)->Unit) {
    val type=MaterialTheme.typography
    val colors=MaterialTheme.colorScheme
    val goals by heat.goals.collectAsStateWithLifecycle()
    val active by heat.active.collectAsStateWithLifecycle()
    val goal=goals[zone.id]?.takeIf { it.matches(zone) }
    val target=goal?.base ?: zone.target
    val range=zone.range
    var draft by remember(zone.id,target,range,zone.reason) { mutableStateOf<Int?>(null) }
    val next=draft ?: target
    val changed=next!=target
    val accent=if(zone.online) roomAccent(zone.name) else colors.onSurfaceVariant
    val now=if(zone.online) degreesLabel(zone.current) else "—"
    val desired=degreesLabel(if(zone.online && next!=null) range?.degrees(next) else null)
    @Composable fun Reading() {
        Column {
            Text("Зараз",style=type.labelMedium,color=colors.onSurfaceVariant)
            Text(now,style=type.headlineMedium,fontWeight=FontWeight.SemiBold)
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp),
                modifier=Modifier.semantics(mergeDescendants=true) {
                    contentDescription="Вологість повітря · "+(zone.humidity?.let { humidityLabel(it) }?:"немає даних")
                }) {
                val tint=if(zone.humidity!=null) accent else colors.onSurfaceVariant
                androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
                    val drop=androidx.compose.ui.graphics.Path().apply {
                        moveTo(size.width*.5f,size.height*.03f)
                        cubicTo(size.width*.4f,size.height*.2f,size.width*.13f,size.height*.43f,size.width*.13f,size.height*.6f)
                        cubicTo(size.width*.13f,size.height*1.08f,size.width*.87f,size.height*1.08f,size.width*.87f,size.height*.6f)
                        cubicTo(size.width*.87f,size.height*.43f,size.width*.6f,size.height*.2f,size.width*.5f,size.height*.03f)
                        close()
                    }
                    drawPath(drop,tint)
                }
                Text(humidityLabel(zone.humidity),style=type.labelLarge,color=tint)
            }
        }
    }
    @Composable fun Target() {
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            Text(if(saving) "Зберігаю…" else if(changed) "Нова ціль" else "Ціль",style=type.labelMedium,color=accent)
            Surface(shape=RoundedCornerShape(24.dp),color=roomSurface(zone.name,zone.online),contentColor=accent) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    @Composable fun Step(direction:Int) {
                        val raw=next?.let { zone.adjust(it,direction) }
                        val action=if(direction<0) "Зменшити" else "Збільшити"
                        IconButton(onClick={draft=raw},enabled=raw!=null && !saving,
                            modifier=Modifier.size(48.dp).semantics { contentDescription="$action температуру · ${zone.name}" }) {
                            Text(if(direction<0) "−" else "+",style=type.headlineSmall)
                        }
                    }
                    Step(-1)
                    Box(Modifier.widthIn(min=66.dp),contentAlignment=Alignment.Center) {
                        Text(desired,style=type.titleLarge,fontWeight=FontWeight.Bold,
                            modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
                    }
                    Step(1)
                }
            }
        }
    }
    Surface(shape=RoundedCornerShape(20.dp),color=colors.surface,modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.background(roomGradient(zone.name,zone.online,if(zone.heating==true) .85f else .4f)).padding(start=16.dp,end=16.dp,top=4.dp,bottom=14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { RoomClimate(heat,zone,canSave) }
                if(saving) {
                    Spacer(Modifier.width(12.dp))
                    CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp)
                }
            }
            if(pause!=null) {
                val until=java.time.Instant.ofEpochMilli(pause.until).atZone(homeZone).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                Text("Провітрювання · до $until",style=type.labelLarge,color=colors.primary)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if(maxWidth<268.dp || LocalDensity.current.fontScale>1.2f) {
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) { Reading(); Target() }
                } else {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                        Reading()
                        VerticalDivider(Modifier.height(40.dp))
                        Target()
                    }
                }
            }
            if(goal!=null && goal.last!=goal.base && range!=null)
                Text("За прогнозом · на термостаті "+degreesLabel(range.degrees(goal.last)),style=type.bodySmall,color=accent)
            else if(active!=null && goal==null && zone.reason.isBlank())
                Text("Поки вручну · зміни ціль, щоб підключити прогноз",style=type.bodySmall)
            if(zone.reason.isNotBlank()) Text(zone.reason,style=type.bodySmall,color=colors.onSurfaceVariant)
            if(changed && !saving && next!=null) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,verticalAlignment=Alignment.CenterVertically) {
                    TextButton({draft=null}) { Text("Скасувати") }
                    Button({apply(next)},enabled=canSave && zone.allows(next)) { Text("Застосувати") }
                }
            }
        }
    }
}

@Composable internal fun FloorSettings(control:LightControl,connect:()->Unit) {
    val state by control.floors.collectAsStateWithLifecycle()
    val account by control.ui.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    val type=MaterialTheme.typography
    var details by remember { mutableStateOf(false) }
    Panel {
        Text("Smart Life",style=type.titleMedium)
        Text(if(account.paired && state.at==0L) "Підключено" else if(account.paired) "Термостатів · ${state.zones.size}" else "Акаунт не підключено")
        TextButton(connect) { Text(if(account.paired) "Мережа й обліковий запис" else "Підключити Smart Life") }
    }
    if(account.paired) {
        WindowSettings(control,state)
        SupplySettings(control.heat)
        HistorySettings(control.heat.history)
        OutlinedButton({
            details=true
            scope.launch(Dispatchers.IO) { control.loadFloors() }
        },enabled=!state.busy) { Text("Перевірити термостати") }
        if(state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(state.failed) Text(state.message,color=MaterialTheme.colorScheme.error)
        TextButton({ details=!details }) { Text(if(details) "Сховати параметри" else "Діагностика термостатів") }
        if (details) Panel {
            SelectionContainer {
                Text(state.zones.joinToString("\n\n") { it.name+"\n"+it.diagnostic }+"\n"+state.other,style=type.bodySmall)
            }
        }
    }
}

@Composable private fun HistorySettings(history:HistoryStore) {
    val enabled by history.enabled.collectAsStateWithLifecycle()
    val issue by history.problem.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var disable by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Самокалібрування",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            Switch(enabled,{ value ->
                if(value) scope.launch(Dispatchers.IO) { history.reset(true) }
                else { disable=true;confirm=true }
            })
        }
        Text("Приблизно кожні 30 хв, також у ручному режимі. До 14 днів, 672 виміри на кімнату. Історія тільки на телефоні. Впливає лише на режим «За прогнозом».",style=MaterialTheme.typography.bodySmall)
        if(issue.isNotEmpty()) Text(issue,color=MaterialTheme.colorScheme.error)
        if(enabled) TextButton({disable=false;confirm=true}) { Text("Очистити історію") }
    }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text(if(disable) "Вимкнути й очистити?" else "Очистити історію?")},
        text={Text("Статистику та оцінки часу реакції буде скинуто для всіх кімнат. Температури та сценарії збережуться.")},
        confirmButton={TextButton({val on=!disable;confirm=false;scope.launch(Dispatchers.IO) { history.reset(on) }}) {Text("Очистити")}},
        dismissButton={TextButton({confirm=false}) {Text("Назад")}})
}


@Composable private fun WindowSettings(control:LightControl,state:Floors) {
    val air=control.air
    val rooms by air.rooms.collectAsStateWithLifecycle()
    val pauses by air.pauses.collectAsStateWithLifecycle()
    val running by air.running.collectAsStateWithLifecycle()
    val message by air.message.collectAsStateWithLifecycle()
    val type=MaterialTheme.typography
    LaunchedEffect(Unit) { if(state.zones.isEmpty()) withContext(Dispatchers.IO) { control.loadFloors() } }
    Panel(active=running) {
        Text("Провітрювання",style=type.titleLarge)
        Text("Якщо за 5 хв температура впаде на 1 °C, знизимо ціль на 15 хв. Потім повернемо її, якщо ти не змінив її вручну.",style=type.bodyMedium)
        Text("Телефон перевіряє Smart Life приблизно раз на хвилину. Потрібні інтернет і фонове сповіщення. Без зв’язку відновлення може запізнитися.",style=type.bodySmall)
        if(message.isNotBlank()) Text(message,color=MaterialTheme.colorScheme.error)
        if(rooms.isNotEmpty() && !running) TextButton({air.select(rooms)}) { Text("Відновити спостереження") }
        state.zones.forEach { z ->
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    RoomName(z.name,z.online)
                    Text(when {
                        z.id in pauses -> if(z.id in rooms) "Пауза нагрівання" else "Повертаємо температуру"
                        z.reason.isNotBlank() -> z.reason
                        z.id in rooms && running -> "Спостерігаємо"
                        z.id in rooms -> "Зупинено"
                        else -> "Вимкнено"
                    },style=type.bodySmall)
                }
                Switch(z.id in rooms,{ on -> air.select(if(on) rooms+z.id else rooms-z.id) },
                    enabled=z.id in rooms || (z.online && z.reason.isBlank()))
            }
        }
        if(rooms.isNotEmpty()) TextButton({air.select(emptySet())}) { Text("Вимкнути для всіх") }
    }
}
