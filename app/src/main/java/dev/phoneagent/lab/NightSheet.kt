package dev.phoneagent.lab

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private fun clock(m:Int)="%02d:%02d".format(m/60,m%60)

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun NightSummary(control:LightControl,state:Floors) {
    val nights=control.nights
    val saved by nights.config.collectAsStateWithLifecycle()
    val status by nights.status.collectAsStateWithLifecycle()
    val away by nights.away.collectAsStateWithLifecycle()
    val colors=MaterialTheme.colorScheme
    val type=MaterialTheme.typography
    var edit by remember { mutableStateOf(false) }
    val paused=saved.enabled && (saved.rooms-away).isEmpty()
    val surface=colors.primaryContainer
    Surface(onClick={edit=true},shape=RoundedCornerShape(18.dp),color=surface) {
        Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(surface,colors.tertiaryContainer)))
            .padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            val ink=colors.onPrimaryContainer
            Canvas(Modifier.size(24.dp)) {
                drawCircle(ink,size.width*.41f)
                drawCircle(surface,size.width*.36f,Offset(size.width*.65f,size.height*.34f))
                drawCircle(ink,size.width*.06f,Offset(size.width*.79f,size.height*.19f))
            }
            Column(Modifier.weight(1f)) {
                Text(if(saved.enabled) "${clock(saved.start)} – ${clock(saved.end)}" else "Нічний режим",style=type.titleMedium)
                Text(when {
                    paused -> "На паузі до повернення"
                    !saved.enabled -> "Налаштувати час і температуру"
                    else -> if(saved.adaptive) "Щодня з урахуванням інерції" else "Щодня за часом"
                },style=type.bodySmall)
                if(status.isNotBlank() && (status.contains("·") || status.startsWith("Діє")))
                    Text(status,style=type.bodySmall)
            }
            if(saved.enabled) Text("−${saved.drop}°",style=type.headlineSmall)
            Icon(Icons.Default.KeyboardArrowRight,"Нічний режим",tint=colors.onTertiaryContainer)
        }
    }
    if(!edit) return
    val context=LocalContext.current
    var draft by remember { mutableStateOf(saved) }
    val weather by control.heat.weather.collectAsStateWithLifecycle()
    val supply by control.heat.supply.collectAsStateWithLifecycle()
    val logs by control.heat.history.logs.collectAsStateWithLifecycle()
    val valid=draft.start!=draft.end && draft.rooms.isNotEmpty()
    ModalBottomSheet(onDismissRequest={edit=false},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal=20.dp).padding(bottom=16.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Нічний режим",Modifier.weight(1f),style=type.headlineSmall)
                Switch(draft.enabled,{draft=draft.copy(enabled=it)})
            }
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).padding(vertical=14.dp),
                verticalArrangement=Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    listOf(true,false).forEach { evening ->
                        val m=if(evening) draft.start else draft.end
                        Surface(onClick={
                            android.app.TimePickerDialog(context,{ _,h,min ->
                                draft=if(evening) draft.copy(start=h*60+min) else draft.copy(end=h*60+min)
                            },m/60,m%60,true).show()
                        },modifier=Modifier.weight(1f),shape=RoundedCornerShape(20.dp),
                            color=if(evening) colors.primaryContainer else colors.tertiaryContainer) {
                            Column(Modifier.padding(16.dp)) {
                                Text(if(evening) "До сну" else "До підйому",style=type.labelLarge)
                                Text(clock(m),style=type.headlineMedium)
                            }
                        }
                    }
                }
                if(draft.start==draft.end) Text("Обери різний час сну й підйому",color=colors.error)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Зниження",Modifier.weight(1f),style=type.titleMedium)
                    FilledTonalIconButton({draft=draft.copy(drop=draft.drop-1)},enabled=draft.drop>1) { Text("−",style=type.titleLarge) }
                    Text(" ${draft.drop} °C ",style=type.titleLarge)
                    FilledTonalIconButton({draft=draft.copy(drop=draft.drop+1)},enabled=draft.drop<5) { Text("+",style=type.titleLarge) }
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end=12.dp)) {
                        Text("Враховувати інерцію",style=type.titleMedium)
                        Text(if(draft.adaptive) "Підлога почне остигати й нагріватися заздалегідь." else "Цілі зміняться за розкладом.",style=type.bodySmall)
                    }
                    Switch(draft.adaptive,{draft=draft.copy(adaptive=it)})
                }
                HorizontalDivider()
                Text("Кімнати",style=type.titleMedium)
                if(state.zones.isEmpty()) Text("Онови список термостатів")
                state.zones.forEach { z ->
                    val selected=z.id in draft.rooms
                    val base=if(z.id in away) z.range?.let { if(z.target!=null) control.heat.base(z,Scene.HOME) else null } else nights.original(z)
                    val plan=remember(z,draft,base,weather,supply,logs) {
                        if(selected && base!=null) control.heat.nightTiming(draft,z,base,System.currentTimeMillis()) else NightTiming()
                    }
                    Surface(onClick={draft=draft.copy(rooms=if(selected) draft.rooms-z.id else draft.rooms+z.id)},
                        shape=RoundedCornerShape(18.dp),color=if(selected) roomSurface(z.name,z.online) else colors.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(z.name,style=type.titleMedium)
                                if(z.id in away) Text("На паузі до повернення",style=type.bodySmall)
                                else if(!z.online || z.reason.isNotBlank()) Text(z.reason,style=type.bodySmall)
                                else if(selected && draft.adaptive && draft.start!=draft.end)
                                    Text("≈ ${clock(plan.start(draft))} знизити · ${clock(plan.end(draft))} нагріти",style=type.bodySmall)
                            }
                            if(selected && base!=null && z.range!=null)
                                Text(degreesLabel(z.range.degrees(draft.target(base,z.range))),style=type.titleMedium)
                            Spacer(Modifier.width(10.dp))
                            Checkbox(selected,null)
                        }
                    }
                }
                Text("Час київський. Перевірка приблизно кожні 15 хв за наявності інтернету. Фактична температура залежить від умов у кімнаті.",style=type.bodySmall,color=colors.onSurfaceVariant)
                if(draft.enabled && draft.rooms.isEmpty()) Text("Вибери хоча б одну кімнату",color=colors.primary)
            }
            Button({nights.save(draft);edit=false},Modifier.fillMaxWidth().heightIn(min=52.dp),
                enabled=draft!=saved && (!draft.enabled || valid)) {
                Text(when {
                    draft.enabled -> "Зберегти розклад"
                    saved.enabled -> "Вимкнути розклад"
                    else -> "Зберегти без увімкнення"
                })
            }
        }
    }
}
