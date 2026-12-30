package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import java.util.Locale

private fun Double.label()=String.format(Locale.US,"%.1f",this).removeSuffix(".0").replace('.',',')
private fun String.number()=replace(',','.').toDoubleOrNull()
@Composable private fun Numeric(value:String,label:String,set:(String)->Unit) {
    OutlinedTextField(value,{ if(it.length<=6 && it.all { ch->ch.isDigit() || ch=='.' || ch==',' }) set(it) },
        singleLine=true,modifier=Modifier.fillMaxWidth(),label={Text(label)},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal))
}

@Composable internal fun RoomClimate(heat:HeatStore,zone:HeatingZone,enabled:Boolean) {
    val logs by heat.history.logs.collectAsStateWithLifecycle()
    val enabledLearning by heat.history.enabled.collectAsStateWithLifecycle()
    val log=logs[zone.id]
    var revision by remember(zone.id) { mutableIntStateOf(0) }
    val climate=remember(zone.id,log,revision) { heat.climate(zone.id) }
    val learned=log?.fit?.hours
    val status=when {
        !enabledLearning -> "Параметри"
        learned!=null -> "≈ "+learned.label()+" год"
        else -> "Калібрування"
    }
    var open by remember { mutableStateOf(false) }
    TextButton({open=true},enabled=enabled,contentPadding=PaddingValues(horizontal=6.dp)) {
        Text(status,style=MaterialTheme.typography.labelMedium)
    }
    if(open) {
        var area by remember { mutableStateOf(climate.area?.label().orEmpty()) }
        val valid=(area.isBlank() || (area.number()?:0.0) in .5..500.0)
        AlertDialog(onDismissRequest={open=false},title={Text(zone.name)},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Numeric(area,"Опалювана площа, м²") {area=it}
                if(enabledLearning) ReactionHistory(log,climate.lag)
                else Text("Самокалібрування вимкнено в налаштуваннях підлоги.")
            }
        },confirmButton={Button({
            heat.saveRoom(zone.id,climate.copy(area=area.number()))
            revision++
            open=false
        },enabled=valid) { Text("Зберегти") }},dismissButton={TextButton({open=false}) {Text("Скасувати")}})
    }
}

@Composable internal fun HeatPanel(control:LightControl,state:Floors,idle:Boolean) {
    val heat=control.heat
    val forecast by heat.weather.collectAsStateWithLifecycle()
    val loading by heat.loading.collectAsStateWithLifecycle()
    val supply by heat.supply.collectAsStateWithLifecycle()
    val auto by heat.active.collectAsStateWithLifecycle()
    val notice by heat.notice.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    var time by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(forecast) {
        while(isActive) {
            time=System.currentTimeMillis()
            delay(60000)
        }
    }
    val weather=forecast?.takeIf { it.fresh(time) }
    val type=MaterialTheme.typography
    var scene by remember { mutableStateOf<Scene?>(null) }
    val ready=idle && !state.busy && !state.failed && state.zones.isNotEmpty()
    val colors=MaterialTheme.colorScheme
    Surface(shape=RoundedCornerShape(22.dp),color=colors.surface,modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Івано-Франківськ",style=type.labelMedium,color=colors.onSurfaceVariant)
                    Text(when {
                        weather!=null -> degreesLabel(weather.now)+" → "+degreesLabel(weather.next[5])+" за 6 год"
                        loading -> "Оновлення…"
                        else -> "Без прогнозу"
                    },style=type.titleMedium)
                }
                Column(horizontalAlignment=Alignment.End) {
                    Text("Подача води",style=type.labelMedium,color=colors.onSurfaceVariant)
                    Text(supply.label()+" °C",style=type.titleMedium)
                }
            }
            Row(Modifier.fillMaxWidth().background(colors.surfaceVariant,RoundedCornerShape(16.dp)).padding(4.dp)) {
                listOf("Вручну","За прогнозом").forEachIndexed { index,label ->
                    val chosen=(auto!=null)==(index==1)
                    Surface(onClick={
                        if(index==1) scene=Scene.SMART
                        else if(auto!=null) scope.launch(Dispatchers.IO) { control.stopHeating() }
                    },enabled=if(index==0) idle else ready,shape=RoundedCornerShape(13.dp),
                        color=if(chosen) colors.primary else colors.surfaceVariant,
                        modifier=Modifier.weight(1f).semantics { selected=chosen }) {
                        Box(Modifier.heightIn(min=48.dp),contentAlignment=Alignment.Center) {
                            Text(label,style=type.labelLarge)
                        }
                    }
                }
            }
            if(auto!=null) TextButton({scene=Scene.SMART},enabled=ready,contentPadding=PaddingValues(0.dp)) {
                Text("Змінити базові температури · ±0,5 °C")
            }
            if(notice.isNotBlank()) Text(notice,style=type.bodySmall)
            HorizontalDivider()
            Text("Разові сценарії",style=type.titleSmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Scene.entries.filterNot { it==Scene.SMART }.forEach { item ->
                    Surface(onClick={scene=item},enabled=ready,modifier=Modifier.weight(1f),
                        shape=RoundedCornerShape(16.dp),color=colors.primaryContainer) {
                        Column(Modifier.padding(vertical=12.dp,horizontal=3.dp),horizontalAlignment=Alignment.CenterHorizontally,
                            verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            Icon(when(item) {
                                Scene.HOME -> Icons.Default.Home
                                Scene.NIGHT -> Icons.Default.Star
                                else -> Icons.Default.Place
                            },null,Modifier.size(21.dp))
                            Text(item.title,style=type.labelMedium)
                        }
                    }
                }
            }
        }
    }
    scene?.let { chosen ->
        ScenarioPreview(heat,state,chosen,weather,supply,time,{scene=null}) { changes,automatic ->
            scene=null
            scope.launch(Dispatchers.IO) { control.applyScene(chosen,changes,automatic) }
        }
    }
}

@Composable private fun ScenarioPreview(heat:HeatStore,state:Floors,scene:Scene,weather:Outlook?,supply:Double,
    time:Long,dismiss:()->Unit,apply:(List<HeatChange>,Boolean)->Unit) {
    val type=MaterialTheme.typography
    val eligible=state.zones.filter { it.target!=null && it.allows(it.target) }
    val targets=remember(scene,state.at) { mutableStateMapOf<String,Int>() }
    val excluded=remember(scene,state.at) { mutableStateMapOf<String,Boolean>() }
    val automatic=scene==Scene.SMART
    val options=eligible.map { z ->
        val base=targets[z.id]?:heat.base(z,scene)
        HeatChange(z,base,suggest(z,scene,base,heat.climate(z.id),supply,weather,time))
    }
    val chosen=options.filter { (excluded[it.zone.id]?:(!heat.included(it.zone,scene)))==false }
    val useAuto=automatic
    AlertDialog(onDismissRequest=dismiss,title={Text(scene.title)},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            if(automatic) {
                Text("База → ціль зараз. Приблизно щогодини враховуємо прогноз, подачу й інертність. Поправка до ±0,5 °C від бази.",style=type.bodySmall)
                if(weather==null) Text("Потрібен свіжий прогноз. Потягни екран кімнат вниз.",color=MaterialTheme.colorScheme.error)
            } else Text("Застосувати один раз без погодних поправок. Вибрані температури збережуться для цього сценарію.",style=type.bodySmall)
            if(heat.active.value!=null) Text("Застосування замінить попередню автоматику.",style=type.bodySmall)
            options.forEach { (z,base,p) ->
                val r=requireNotNull(z.range)
                val selected=!(excluded[z.id]?:(!heat.included(z,scene)))
                HorizontalDivider()
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(selected,{excluded[z.id]=!it})
                    Text(z.name,style=type.titleMedium)
                }
                if(selected) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                        @Composable fun Adjust(direction:Int) {
                            val raw=z.adjust(base,direction)
                            IconButton({targets[z.id]=requireNotNull(raw)},enabled=raw!=null,modifier=Modifier.semantics {
                                contentDescription=z.name+if(direction<0) " · знизити" else " · підвищити"
                            }) { Text(if(direction<0) "−" else "+",style=type.titleLarge) }
                        }
                        Adjust(-1)
                        Text(degreesLabel(r.degrees(base))+(if(automatic) " → "+degreesLabel(r.degrees(p.raw)) else ""),style=type.titleMedium)
                        Adjust(1)
                    }
                    if(automatic) Text(p.note+(p.outside?.let { " · "+degreesLabel(it)+" через ${p.hours} год" }?:""),style=type.bodySmall)
                }
            }
            (state.zones-eligible.toSet()).forEach { Text(it.name+" · "+it.reason,style=type.bodySmall) }
        }
    },confirmButton={
        Button({apply(chosen,useAuto)},enabled=(!automatic || weather!=null) && chosen.isNotEmpty() && !state.busy && !state.failed) {
            Text(if(useAuto) "Увімкнути авто" else "Застосувати")
        }
    },dismissButton={ TextButton(dismiss) {Text("Назад")} })
}

@Composable private fun ReactionHistory(log:ThermalLog?,fallback:Double) {
    val type=MaterialTheme.typography
    val colors=MaterialTheme.colorScheme
    val fit=log?.fit ?: ResponseFit()
    val points=log?.points.orEmpty()
    Text(fit.hours?.let { "Час реакції ≈ "+it.label()+" год" } ?: "Збираємо дані",style=type.titleMedium)
    Text("Вимірів · ${points.size}   Циклів · ${fit.cycles}",style=type.bodyMedium)
    val last=points.lastOrNull()
    if(last!=null) {
        val stamp=java.text.SimpleDateFormat("dd.MM HH:mm",Locale.getDefault()).format(java.util.Date(last.time))
        Text("Останній вимір · $stamp",style=type.bodySmall)
        val start=System.currentTimeMillis()-48*HALF_HOUR
        val day=points.filter { it.time>=start }
        if(day.size>=2) {
            val low=day.minOf { minOf(it.actual,it.goal) }-2
            val high=day.maxOf { maxOf(it.actual,it.goal) }+2
            Text("24 год · ${degreesLabel(day.minOf { it.actual }/10.0)} – ${degreesLabel(day.maxOf { it.actual }/10.0)}",style=type.labelLarge)
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(80.dp)) {
                fun x(p:HeatSample)=size.width*((p.time-start)/86400000f).coerceIn(0f,1f)
                fun y(n:Int)=size.height*(high-n)/(high-low)
                for((a,b) in day.zipWithNext()) {
                    if(b.time-a.time>MAX_GAP) continue
                    drawLine(colors.outline,androidx.compose.ui.geometry.Offset(x(a),y(a.goal)),
                        androidx.compose.ui.geometry.Offset(x(b),y(a.goal)),1.dp.toPx(),
                        pathEffect=androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(7f,5f)))
                    drawLine(colors.primary,androidx.compose.ui.geometry.Offset(x(a),y(a.actual)),
                        androidx.compose.ui.geometry.Offset(x(b),y(b.actual)),2.dp.toPx())
                }
                for(p in day) drawCircle(colors.primary,1.6.dp.toPx(),androidx.compose.ui.geometry.Offset(x(p),y(p.actual)))
            }
            Text("Суцільна — у кімнаті, пунктир — задана",style=type.bodySmall)
        }
    }
    Text(when {
        fit.hours==null -> "Потрібні щонайменше 4 схожі цикли за добу або довше. Поки базова оцінка — ${fallback.label()} год."
        fit.inferred -> "Початок нагріву оцінено непрямо за температурою та ціллю."
        else -> "Оцінка за станом нагріву термостата."
    },style=type.bodySmall)
    Text("Рахуємо час до стійкого підвищення на 0,2 °C. Довгі перерви між вимірами пропускаємо.",style=type.bodySmall)
}

@Composable internal fun SupplySettings(heat:HeatStore) {
    val supply by heat.supply.collectAsStateWithLifecycle()
    var water by remember { mutableStateOf(false) }
    Panel {
        Text("Параметри опалення",style=MaterialTheme.typography.titleMedium)
        OutlinedButton({water=true},Modifier.fillMaxWidth()) { Text("Подача води · "+supply.label()+" °C   ·   Змінити") }
        Text("Прогноз для Івано-Франківська · Open-Meteo.com",style=MaterialTheme.typography.bodySmall)
    }
    if(water) {
        var text by remember { mutableStateOf(supply.label()) }
        AlertDialog(onDismissRequest={water=false},title={Text("Подача води")},text={
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Numeric(text,"Фактична температура, °C") {text=it}
                Text("Введи значення, виставлене на колекторі. Застосунок використовує його для прогнозу. Клапан регулюється вручну.")
            }
        },confirmButton={Button({heat.setSupply(requireNotNull(text.number())); water=false},enabled=(text.number()?:0.0) in 5.0..90.0) {Text("Зберегти")}},
            dismissButton={TextButton({water=false}) {Text("Скасувати")}})
    }
}
