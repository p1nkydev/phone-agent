package dev.phoneagent.lab

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private fun elapsed(ms:Long)=when {
    ms in 1..59999 -> "<1 хв"
    ms<3600000 -> "${ms/60000} хв"
    else -> "${ms/3600000} год ${ms/60000%60} хв"
}
private fun area(n:Double)=String.format(Locale.US,"%.1f м²",n).replace('.',',')
private fun stamp(seconds:Long)=Instant.ofEpochSecond(seconds).atZone(homeZone).format(DateTimeFormatter.ofPattern("dd.MM.yy HH:mm"))

@Composable private fun Periods(days:Int,pick:(Int)->Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        for((n,title) in listOf(1 to "Сьогодні",7 to "7 днів",30 to "30 днів",180 to "Пів року",365 to "Рік"))
            FilterChip(days==n,{ pick(n) },{ Text(title) })
    }
}

@Composable internal fun LightStatsButton(control:LightControl,lamps:List<Lamp>) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({open=true},Modifier.fillMaxWidth()) { Text("Статистика світла") }
    if(!open) return
    val traces by control.usage.traces.collectAsStateWithLifecycle()
    val enabled by control.usage.enabled.collectAsStateWithLifecycle()
    val owner=LocalLifecycleOwner.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var checking by remember { mutableStateOf(false) }
    LaunchedEffect(owner,control,enabled) {
        withContext(Dispatchers.IO) { control.usage.load() }
        if(enabled) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                while(isActive) {
                    now=System.currentTimeMillis()
                    delay(1000)
                }
            }
            while(isActive) {
                checking=true
                try { withContext(Dispatchers.IO) { control.sampleLights() } }
                finally { checking=false }
                delay(60000)
            }
        }
    }
    var days by remember { mutableIntStateOf(7) }
    val type=MaterialTheme.typography
    AlertDialog(onDismissRequest={open=false},title={Text("Освітлення")},text={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Periods(days) { days=it }
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if(!enabled) Text("Збір призупинено в налаштуваннях світла.")
                if(enabled && checking) Text("Перевіряю стан…",style=type.bodySmall)
                val start=homeDay(now).toEpochDay()-days+1
                val rooms=lamps.map { lamp ->
                    val trace=traces[lamp.id]
                    lamp to (if(enabled) trace?.live(now) else trace)?.days.orEmpty().filterKeys { it in start until start+days }
                        .values.fold(LightDay(),LightDay::plus)
                }.sortedByDescending { it.second.lit }
                if(rooms.isEmpty()) Text("Онови список ламп.")
                for((lamp,d) in rooms) {
                    HorizontalDivider()
                    Text(lamp.name,style=type.titleMedium)
                    val t=traces[lamp.id]
                    val fresh=enabled && t!=null && now-t.at in -2000L..120000L
                    val lit=fresh && t?.power==true
                    if(enabled && t!=null) Text(when {
                        !fresh -> "Очікуємо свіжих даних"
                        lit -> "Бачу ввімкненим з "+stamp((if(t.since>0) t.since else t.at)/1000).takeLast(5)
                        t.offline -> "Офлайн"
                        t.power==false -> "Вимкнено"
                        else -> "Стан невідомий"
                    },style=type.bodySmall)
                    if(d.known==0L) Text(if(lit) "Починаю відлік…" else "Немає вимірів за період",style=type.bodySmall)
                    else {
                        Text("Світило ≈ "+(if(lit && d.lit<3600000L) "${d.lit/60000} хв ${d.lit/1000%60} с" else elapsed(d.lit)),style=type.titleLarge,color=MaterialTheme.colorScheme.primary)
                        LinearProgressIndicator(progress={d.lit.toFloat()/d.known},modifier=Modifier.fillMaxWidth())
                        Text("Час спостереження · "+elapsed(d.known),style=type.bodySmall)
                        if(d.white>0) Text("Середня яскравість білого · ${(d.weighted/10.0/d.white).roundToInt()}%",style=type.bodySmall)
                    }
                }
                Text("У фоні перевіряємо приблизно кожні 15 хв, тут — щохвилини. Час до першого виміру невідомий. Переходи між увімкненим станом і офлайном оцінюємо за серединою інтервалу до 30 хв. Короткі ввімкнення можна пропустити.",style=type.bodySmall)
            }
        }
    },confirmButton={TextButton({open=false}) { Text("Закрити") }})
}

@Composable internal fun RobotStatsButton(rock:RockControl,available:Boolean) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({open=true},Modifier.fillMaxWidth()) { Text("Статистика прибирань") }
    if(!open) return
    val history by rock.records.data.collectAsStateWithLifecycle()
    var days by remember { mutableIntStateOf(30) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(refresh,available) {
        if(!available) return@LaunchedEffect
        busy=true
        try {
            withContext(Dispatchers.IO) { rock.loadUsage() }
            failed=false
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { failed=true }
        finally { busy=false }
    }
    val type=MaterialTheme.typography
    AlertDialog(onDismissRequest={open=false},title={Text("Прибирання")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(!available) Text("Оновлення доступне після завершення команди чи нагляду за миттям.")
            if(failed) Text("Не вдалося оновити лічильники.",color=MaterialTheme.colorScheme.error)
            history.totals?.let { t ->
                Text("За весь час · Roborock",style=type.labelLarge)
                Text(area(t.area),style=type.headlineMedium,color=MaterialTheme.colorScheme.primary)
                Text("${t.count} прибирань · "+elapsed(t.seconds*1000))
                if(t.count>0) Text("У середньому "+area(t.area/t.count)+" за запуск",style=type.bodySmall)
                if(history.updated>0) Text("Оновлено "+stamp(history.updated/1000),style=type.bodySmall)
            }
            HorizontalDivider()
            Periods(days) { days=it }
            val since=firstDay(days).atStartOfDay(homeZone).toEpochSecond()
            val runs=history.runs.filter { it.start>=since }
            if(runs.isEmpty() && !busy) Text("За цей період немає завантажених записів.")
            if(runs.isNotEmpty()) {
                val total=runs.sumOf { it.area }
                val time=runs.sumOf { it.seconds }
                Text(area(total)+" · "+elapsed(time*1000),style=type.titleLarge)
                Text("Запусків · ${runs.size}   Завершено · ${runs.count { it.complete }}")
                if(time>0) Text("Продуктивність · "+area(total*3600/time)+"/год")
                Text("Останні прибирання",style=type.titleMedium)
                for(r in runs.take(8)) {
                    Text(stamp(r.start)+" · "+area(r.area)+" · "+elapsed(r.seconds*1000),style=type.bodySmall)
                }
            }
            if(history.missing>0) Text("Ще записів для завантаження · ${history.missing}")
            Text("За період враховано лише доступні записи. Робот може не зберігати давні прибирання. Відкривай статистику для поповнення архіву.",style=type.bodySmall)
        }
    },dismissButton={TextButton({refresh++},enabled=available && !busy) { Text(if(history.missing>0) "Довантажити" else "Оновити") }},
        confirmButton={TextButton({open=false}) { Text("Закрити") }})
}
