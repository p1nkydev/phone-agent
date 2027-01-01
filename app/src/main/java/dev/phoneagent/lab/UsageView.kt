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

@Composable internal fun RobotStatsDialog(rock:RockControl,available:Boolean,close:()->Unit) {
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
    AlertDialog(onDismissRequest=close,title={Text("Прибирання")},text={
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
        confirmButton={TextButton(close) { Text("Закрити") }})
}
