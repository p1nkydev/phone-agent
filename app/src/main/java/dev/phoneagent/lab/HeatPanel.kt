package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
    Row(Modifier.fillMaxWidth().clickable(enabled=enabled,onClickLabel="Параметри кімнати") { open=true }
        .heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { RoomName(zone.name,zone.online) }
        Text(status,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)
        Icon(Icons.Default.Edit,null,Modifier.size(16.dp),tint=MaterialTheme.colorScheme.primary)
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
    val away by control.nights.away.collectAsStateWithLifecycle()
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
                        if(index==1 && !chosen) scope.launch(Dispatchers.IO) { control.enableForecast() }
                        else if(index==0 && auto!=null) scope.launch(Dispatchers.IO) { control.stopHeating() }
                    },enabled=if(index==0) idle && !state.busy else ready && away.isEmpty(),shape=RoundedCornerShape(13.dp),
                        color=if(chosen) colors.primary else colors.surfaceVariant,
                        modifier=Modifier.weight(1f).semantics { selected=chosen }) {
                        Box(Modifier.heightIn(min=48.dp),contentAlignment=Alignment.Center) {
                            Text(label,style=type.labelLarge)
                        }
                    }
                }
            }
            Text(if(away.isNotEmpty()) "Прогноз призупинено до повернення." else if(auto!=null) "Цілі змінюй на картках. Прогноз коригує нагрів до ±0,5 °C." else "За прогнозом · підключити всі доступні кімнати з поточними цілями.",style=type.bodySmall)
            ComfortStats(heat,state)
            if(notice.isNotBlank()) Text(notice,style=type.bodySmall)
            NightSummary(control,state)
            Surface(onClick={scene=if(away.isEmpty()) Scene.AWAY else Scene.HOME},
                enabled=ready,shape=RoundedCornerShape(18.dp),color=colors.secondaryContainer) {
                Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Icon(if(away.isEmpty()) Icons.Default.Home else Icons.Default.Place,null)
                    Column(Modifier.weight(1f)) {
                        Text(if(away.isEmpty()) "Вдома" else "Поза домом",style=type.titleMedium)
                        Text(if(away.isEmpty()) "Звичайний режим" else "Кімнат на паузі · ${away.size}",style=type.bodySmall)
                    }
                    Text(if(away.isEmpty()) "Я йду" else "Я вдома",style=type.labelLarge)
                    Icon(Icons.Default.KeyboardArrowRight,null)
                }
            }
        }
    }
    scene?.let { chosen ->
        ScenarioPreview(heat,control.nights,state,chosen,weather,supply,time,{scene=null}) { changes,automatic ->
            scene=null
            scope.launch(Dispatchers.IO) { control.applyScene(chosen,changes,automatic) }
        }
    }
}

@Composable private fun ScenarioPreview(heat:HeatStore,nights:Nights,state:Floors,scene:Scene,weather:Outlook?,supply:Double,
    time:Long,dismiss:()->Unit,apply:(List<HeatChange>,Boolean)->Unit) {
    val type=MaterialTheme.typography
    val eligible=state.zones.filter { (scene!=Scene.HOME || it.id in nights.away.value) && it.target!=null && it.allows(it.target) }
    val excluded=remember(scene,state.at) { mutableStateMapOf<String,Boolean>() }
    val options=eligible.map { z ->
        val base=if(scene==Scene.AWAY) scenarioTarget(z,heat.goals.value[z.id]?.base ?: nights.original(z) ?: requireNotNull(z.target),scene) else heat.base(z,scene)
        HeatChange(z,base,suggest(z,scene,base,heat.climate(z.id),supply,weather,time))
    }
    val chosen=options.filter { (excluded[it.zone.id]?:(scene!=Scene.HOME && !heat.included(it.zone,scene)))==false }
    AlertDialog(onDismissRequest=dismiss,title={Text(scene.title)},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(if(scene==Scene.AWAY) "Знизимо цілі на 2 °C від денних. Нічний розклад для вибраних кімнат призупиниться до повернення." else "Повернемо денні цілі й відновимо нічний розклад.",style=type.bodySmall)
            if(heat.active.value!=null) Text("Застосування замінить попередню автоматику.",style=type.bodySmall)
            options.forEach { (z,base,p) ->
                val r=requireNotNull(z.range)
                val selected=!(excluded[z.id]?:(scene!=Scene.HOME && !heat.included(z,scene)))
                HorizontalDivider()
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(selected,{excluded[z.id]=!it})
                    Text(z.name,style=type.titleMedium)
                }
                if(selected) Text(degreesLabel(r.degrees(base)),style=type.titleMedium)
            }
            (state.zones.filter { scene!=Scene.HOME || it.id in nights.away.value }-eligible.toSet()).forEach { Text(it.name+" · "+it.reason,style=type.bodySmall) }
        }
    },confirmButton={
        Button({apply(chosen,false)},enabled=chosen.isNotEmpty() && !state.busy && !state.failed) {
            Text("Застосувати")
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
