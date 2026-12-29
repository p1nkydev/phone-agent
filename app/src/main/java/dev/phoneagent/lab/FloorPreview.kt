package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date

@Composable internal fun FloorScreen(control:LightControl,settings:()->Unit) {
    val account by control.ui.collectAsStateWithLifecycle()
    val state by control.floors.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    val type=MaterialTheme.typography
    val colors=MaterialTheme.colorScheme
    var edit by remember { mutableStateOf<HeatingZone?>(null) }
    var details by remember { mutableStateOf(false) }
    fun refresh(zone:HeatingZone?=null,raw:Int?=null) {
        scope.launch(Dispatchers.IO) { control.loadFloors(zone,raw) }
    }
    if (!account.paired) {
        Button(settings,Modifier.fillMaxWidth()) { Text("Підключити Smart Life") }
        return
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!state.busy && System.currentTimeMillis()-state.at>30000) refresh()
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Тепла підлога",style=type.titleLarge)
            if (state.at>0) Text("Дані на "+DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(state.at)),style=type.labelMedium)
        }
        TextButton({ refresh() },enabled=!state.busy) { Text("Оновити") }
    }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (state.message.isNotEmpty()) Text(state.message,color=if(state.failed) colors.error else colors.primary)
    if (!state.busy && state.zones.isEmpty() && !state.failed)
        Text("Не знайдено термостатів. Перевір доступ до нових пристроїв у Smart Life.")
    RoomGrid(state.zones,{roomSurface(it.name,it.online)}) { zone ->
        RoomName(zone.name,zone.online)
        Text(if(zone.online) degreesLabel(zone.current) else "—",style=type.headlineMedium)
        Text("Поточна · °C",style=type.labelSmall)
        val target=zone.target?.let { zone.range?.degrees(it) }
        TextButton({ edit=zone },enabled=!state.busy && !state.failed && zone.reason.isEmpty(),
            contentPadding=PaddingValues(0.dp)) {
            Text("Задано  "+degreesLabel(if(zone.online) target else null))
        }
        if (zone.reason.isNotEmpty()) Text(zone.reason,style=type.labelSmall)
    }
    TextButton({ details=!details }) { Text(if(details) "Сховати параметри" else "Діагностика термостатів") }
    if (details) Panel {
        SelectionContainer {
            Text(state.zones.joinToString("\n\n") { it.name+"\n"+it.diagnostic }+"\n"+state.other,style=type.bodySmall)
        }
    }
    Panel {
        Text("Сценарії · попередній вигляд",style=type.titleMedium)
        Text("Подача води   — °C   ·   вручну",style=type.labelLarge)
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("Вдома","Ніч","Поза домом").forEach { label ->
                OutlinedButton({},Modifier.weight(1f),enabled=false,contentPadding=PaddingValues(4.dp)) {
                    Text(label,style=type.labelMedium)
                }
            }
        }
    }
    edit?.let { zone ->
        val start=requireNotNull(zone.target)
        val range=requireNotNull(zone.range)
        var next by remember(zone) { mutableIntStateOf(start) }
        AlertDialog(onDismissRequest={edit=null},title={Text(zone.name)},text={
            Column {
                Text("Задано зараз · "+degreesLabel(range.degrees(start))+"C")
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                    OutlinedButton({next-=range.step},enabled=zone.allows(next-range.step)) { Text("−") }
                    Text(degreesLabel(range.degrees(next))+"C",style=type.headlineSmall)
                    OutlinedButton({next+=range.step},enabled=zone.allows(next+range.step)) { Text("+") }
                }
            }
        },confirmButton={
            Button({ edit=null;refresh(zone,next) },enabled=next!=start && zone.allows(next) && !state.busy && !state.failed) { Text("Застосувати") }
        },dismissButton={TextButton({edit=null}) {Text("Скасувати")}})
    }
}
