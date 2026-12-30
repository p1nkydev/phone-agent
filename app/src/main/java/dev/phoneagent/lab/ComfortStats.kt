package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.*
import java.util.Locale

internal class ComfortSummary(points:List<HeatSample>,smart:Boolean) {
    private val spans=points.zipWithNext().filter { (a,b) ->
        a.comfort>0 && a.comfort==b.comfort && a.forecast==smart && b.forecast==smart &&
            b.time-a.time in 1L..(2*HALF_HOUR)
    }
    private fun duration(test:(HeatSample)->Boolean)=spans.sumOf { (a,b) ->
        if(test(a)) b.time-a.time else 0L
    }
    val total=duration { true }
    val warm=duration { it.actual>it.comfort }
    val peak=spans.maxOfOrNull { (a,b) -> maxOf(a.actual,b.actual)-a.comfort }?.coerceAtLeast(0) ?: 0
    val comfortable=duration { abs(it.actual-it.comfort)<=2 }
    val corrected=duration { it.goal!=it.comfort }
    val known=duration { it.relay!=null }
    val heating=duration { it.relay==true }
    val average=spans.sumOf { (a,b) -> abs(a.actual-a.comfort)*(b.time-a.time) }/10.0/total.coerceAtLeast(1)
    val warmDaily=(warm*1440.0/total.coerceAtLeast(1)).roundToInt()
}

private fun durationLabel(ms:Long)="${ms/3600000} год ${ms/60000%60} хв"
private fun decimal(n:Double)=String.format(Locale.US,"%.2f",n).replace('.',',')

@Composable internal fun ComfortStats(heat:HeatStore,state:Floors) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({open=true},Modifier.fillMaxWidth()) { Text("Статистика температури") }
    if(!open) return
    val logs by heat.history.logs.collectAsStateWithLifecycle()
    val enabled by heat.history.enabled.collectAsStateWithLifecycle()
    val type=MaterialTheme.typography
    AlertDialog(onDismissRequest={open=false},title={Text("Комфорт за 14 днів")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            if(!enabled) Text("Увімкни самокалібрування в налаштуваннях підлоги.")
            else {
                Text("Час у межах ±0,2 °C від твоєї цілі. Перегрів рахуємо від першого перевищення цілі.",style=type.bodySmall)
                for(z in state.zones) {
                    val points=logs[z.id]?.points.orEmpty().filter { System.currentTimeMillis()-it.time in 0 until MAX_SAMPLES*HALF_HOUR }
                    val smart=ComfortSummary(points,true)
                    val manual=ComfortSummary(points,false)
                    HorizontalDivider()
                    Text(z.name,style=type.titleMedium)
                    if(min(smart.total,manual.total)>=86400000L) {
                        val diff=smart.warmDaily-manual.warmDaily
                        Text(when {
                            diff==0 -> "Однаковий час перегріву за добу"
                            diff<0 -> "За прогнозом на ${-diff} хв менше перегріву за добу"
                            else -> "За прогнозом на $diff хв більше перегріву за добу"
                        },style=type.titleSmall,color=MaterialTheme.colorScheme.primary)
                    }
                    for((label,s) in listOf("За прогнозом" to smart,"Вручну" to manual)) {
                        if(s.total==0L) {
                            Text("$label · ще немає даних",style=type.bodySmall)
                            continue
                        }
                        val fraction=s.comfortable.toFloat()/s.total
                        Text("$label · ${(fraction*100).roundToInt()}% біля цілі",style=type.labelLarge)
                        LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth())
                        Text(listOfNotNull(
                            "Спостереження · "+durationLabel(s.total),
                            "Середнє відхилення · "+decimal(s.average)+" °C",
                            "Перегрів · "+durationLabel(s.warm)+" · пік +"+decimal(s.peak/10.0)+" °C",
                            if(s===smart) "Поправка діяла ≈ "+durationLabel(s.corrected) else null,
                            if(s.known>0) "Запит нагріву ≈ "+durationLabel(s.heating)+" з "+durationLabel(s.known) else null
                        ).joinToString("\n"),style=type.bodySmall)
                    }
                }
                Text("Оцінка за вимірами після оновлення. Пропускаємо зміни режиму, цілі та інтервали понад годину. Порівняння за добу з’явиться після 24 год спостережень у кожному режимі.",style=type.bodySmall)
                Text("Погода та цілі могли відрізнятися. Для оцінки економії у гривнях потрібні покази лічильника й тариф. Запити кімнат можуть збігатися в часі.",style=type.bodySmall)
            }
        }
    },confirmButton={TextButton({open=false}) {Text("Закрити")}})
}
