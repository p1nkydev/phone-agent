package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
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
    var climate by remember(zone.id) { mutableStateOf(heat.climate(zone.id)) }
    var open by remember { mutableStateOf(false) }
    TextButton({open=true},enabled=enabled,contentPadding=PaddingValues(horizontal=6.dp)) {
        Text(climate.area?.let { it.label()+" м² · "+climate.lag.label()+" год" }?:"+ Площа",style=MaterialTheme.typography.labelMedium)
    }
    if(open) {
        var area by remember { mutableStateOf(climate.area?.label().orEmpty()) }
        var lag by remember { mutableStateOf(climate.lag.label()) }
        val valid=(area.isBlank() || (area.number()?:0.0) in .5..500.0) && (lag.number()?:0.0) in 1.0..12.0
        AlertDialog(onDismissRequest={open=false},title={Text(zone.name)},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Numeric(area,"Опалювана площа, м²") {area=it}
                Numeric(lag,"Інертність, год (1–12)") {lag=it}
                Text("Скільки часу минає до помітної зміни температури кімнати. Початкова оцінка — 4 год. Без площі розрахунок не робить поправки на розмір кімнати.")
            }
        },confirmButton={Button({
            climate=Climate(area.number(),requireNotNull(lag.number()))
            heat.saveRoom(zone.id,climate)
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
    var water by remember { mutableStateOf(false) }
    Surface(shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surface,modifier=Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal=12.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Івано-Франківськ",style=type.labelMedium)
                    Text(when {
                        weather!=null -> degreesLabel(weather.now)+" → "+degreesLabel(weather.next[5])+" за 6 год"
                        loading -> "Оновлення…"
                        else -> "Без прогнозу"
                    },style=type.titleSmall)
                }
                OutlinedButton({water=true},enabled=idle && !state.busy) { Text("Подача "+supply.label()+"°") }
            }
            val ready=idle && !state.busy && !state.failed && state.zones.isNotEmpty()
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp),modifier=Modifier.fillMaxWidth()) {
                FilterChip(selected=auto==null,onClick={
                    if(auto!=null) scope.launch(Dispatchers.IO) { control.stopHeating() }
                },enabled=idle,label={Text("Вручну")},modifier=Modifier.weight(1f))
                FilterChip(selected=auto!=null,onClick={scene=Scene.SMART},enabled=ready,
                    label={Text("За прогнозом")},modifier=Modifier.weight(1.45f))
            }
            if(auto!=null) Text("Авто · до ±0,5 °C. Натисни «За прогнозом», щоб змінити базу.",style=type.bodySmall)
            Text("Разові сценарії",style=type.labelMedium)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp),modifier=Modifier.fillMaxWidth()) {
                Scene.entries.filterNot { it==Scene.SMART }.forEach { item ->
                    OutlinedButton({scene=item},enabled=ready,modifier=Modifier.weight(if(item==Scene.AWAY) 1.35f else 1f),
                        contentPadding=PaddingValues(horizontal=3.dp,vertical=4.dp)) { Text(item.title,style=type.labelMedium) }
                }
            }
            if(notice.isNotBlank()) Text(notice,style=type.bodySmall)
            Text("Прогноз · Open-Meteo.com",style=type.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
