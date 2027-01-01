package dev.phoneagent.lab

import android.content.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

internal fun billAmount(previous: String, current: String, rate: String, fee: String): BigDecimal? {
    fun number(s: String) = s.trim().replace(',', '.')
        .takeIf { it.matches(Regex("[0-9]{1,12}(\\.[0-9]{1,8})?")) }?.toBigDecimal()
    if (listOf(previous,current,rate,fee).all { it.isBlank() }) return null
    val fixed = number(fee.ifBlank { "0" }) ?: return null
    val usage = if (previous.isBlank() && current.isBlank() && rate.isBlank()) BigDecimal.ZERO else {
        val delta = (number(current) ?: return null) - (number(previous) ?: return null)
        val tariff = number(rate) ?: return null
        if (delta.signum() < 0 || tariff.signum() <= 0) return null
        delta * tariff
    }
    return (usage + fixed).setScale(2, RoundingMode.HALF_UP)
}


internal data class MonthlyBill(
    val id: Int, val title: String, val fields: Map<String,String>,
    val amount: BigDecimal?, val paid: Boolean
)

internal fun monthlyBills(values: Map<String,*>, count: Int, month: YearMonth): List<MonthlyBill> {
    val defaults = listOf("Електроенергія","Вода","Газ","Доставка газу","ОСББ")
    fun get(key: String, fallback: String = "") = values[key] as? String ?: fallback
    return (0 until count).mapNotNull { id ->
        val period = month.toString()
        if (period < get("$id.start") || period >= get("$id.end","9999-12")) return@mapNotNull null
        val prefix = "$id.$period."
        val last = "$id." + month.minusMonths(1) + "."
        val fields = listOf("before","after","rate","fee").associateWith { field ->
            get(prefix + field, when(field) {
                "before" -> get(last + "after")
                "rate","fee" -> get(last + field)
                else -> ""
            })
        }
        val amount = billAmount(fields.getValue("before"),fields.getValue("after"),
            fields.getValue("rate"),fields.getValue("fee"))
        val title = get("$id.title", defaults.getOrNull(id) ?: "Послуга " + (id+1))
        MonthlyBill(id,title,fields,amount,amount != null && get(prefix+"paid") == amount.toPlainString())
    }.sortedBy { if (it.id >= 5) -it.id else it.id }
}

internal fun List<MonthlyBill>.settledAfter(id: Int) = any { it.id == id && it.amount?.signum() == 1 && !it.paid } &&
    all { it.id == id || it.paid || it.amount?.signum() == 0 }

@Composable
internal fun UtilityBills(adding: Boolean, showStats:Boolean, closeStats:()->Unit, closeAdd: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("utility_bills", Context.MODE_PRIVATE) }
    var period by rememberSaveable { mutableStateOf(YearMonth.now().minusMonths(1).toString()) }
    val month = YearMonth.parse(period)
    var count by remember { mutableIntStateOf(prefs.getInt("count",5)) }
    var opened by rememberSaveable { mutableIntStateOf(-1) }
    var revision by remember { mutableIntStateOf(0) }
    val bills = remember(period,count,revision) { monthlyBills(prefs.all,count,month) }
    val total = bills.sumOf { it.amount ?: BigDecimal.ZERO }
    val due = bills.filterNot { it.paid }.sumOf { it.amount ?: BigDecimal.ZERO }
    val missing = bills.count { it.amount == null }
    val label = "%02d.%04d".format(month.monthValue,month.year)
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableIntStateOf(-1) }
    var celebrate by rememberSaveable { mutableStateOf(false) }
    if(showStats) {
        val summary=remember(month,count,revision) {
            val data=prefs.all
            (0L..5L).map { offset ->
                val m=month.minusMonths(offset)
                m to monthlyBills(data,count,m)
            }
        }
        BillStatsDialog(summary,closeStats)
    }
    if (adding) {
        var name by rememberSaveable { mutableStateOf("") }
        AlertDialog(onDismissRequest=closeAdd, title={ Text("Нова послуга") },
            text={ OutlinedTextField(name,{ name=it },singleLine=true,label={ Text("Назва") }) },
            confirmButton={ TextButton({
                prefs.edit().putString("$count.title",name.trim()).putString("$count.start",period)
                    .putInt("count",count+1).apply()
                opened = count
                count++
                closeAdd()
                scope.launch { scroll.scrollTo(0) }
            },enabled=name.isNotBlank()) { Text("Додати") } },
            dismissButton={ TextButton(closeAdd) { Text("Скасувати") } })
    }
    bills.find { it.id == deleting }?.let { bill ->
        AlertDialog(onDismissRequest={ deleting=-1 },title={ Text("Видалити «" + bill.title + "»?") },
            text={ Text("Послуга зникне з $label і всіх наступних місяців. Попередня історія залишиться.") },
            confirmButton={ TextButton({
                prefs.edit().putString("$deleting.end",period).apply()
                opened=-1
                deleting=-1
                revision++
            }) { Text("Видалити",color=MaterialTheme.colorScheme.error) } },
            dismissButton={ TextButton({ deleting=-1 }) { Text("Скасувати") } })
    }
    if (celebrate) {
        AlertDialog(onDismissRequest={ celebrate=false },
            icon={ Icon(Icons.Default.CheckCircle,null,Modifier.size(48.dp),tint=MaterialTheme.colorScheme.primary) },
            title={ Text("Усе оплачено! 🎉") },
            text={ Text("За $label сплачено $total ₴. Можна видихнути й заварити чаю ☕") },
            confirmButton={ TextButton({ celebrate=false }) { Text("Чудово") } })
    }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(scroll).padding(bottom=24.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
            verticalAlignment=Alignment.CenterVertically) {
            IconButton({ opened=-1; period=month.minusMonths(1).toString() }) {
                Icon(Icons.Default.KeyboardArrowLeft,"Попередній місяць")
            }
            Text(label,style=MaterialTheme.typography.titleMedium)
            IconButton({ opened=-1; period=month.plusMonths(1).toString() },enabled=month<YearMonth.now()) {
                Icon(Icons.Default.KeyboardArrowRight,"Наступний місяць")
            }
        }
        if (bills.isEmpty()) Text("Натисни + вгорі, щоб додати послугу.")
        else Panel(active=true) {
            Text(if (missing>0) "До сплати за введеними даними" else if (due.signum()==0) "Усе сплачено" else "Залишилось сплатити")
            Text("$due ₴",style=MaterialTheme.typography.headlineMedium)
            Text("Сплачено " + (total-due) + " ₴ з $total ₴",style=MaterialTheme.typography.bodyMedium)
            if (missing>0) Text("Без розрахунку · $missing",style=MaterialTheme.typography.labelLarge)
        }
        bills.forEach { bill -> key(bill.id,period) {
            val id = bill.id
            val title = bill.title
            val amount = bill.amount
            val prefix = "$id.$period."
            fun read(field: String) = bill.fields.getValue(field)
            val empty = bill.fields.values.all { it.isBlank() }
            Panel(active=bill.paid) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(checked=bill.paid, enabled=amount?.signum()==1, onCheckedChange={ checked ->
                        val edit = prefs.edit()
                        if (checked && amount!=null) {
                            edit.putString(prefix+"paid",amount.toPlainString())
                            bill.fields.forEach { (field,value) -> edit.putString(prefix+field,value) }
                            celebrate = bills.settledAfter(id)
                        } else edit.remove(prefix+"paid")
                        edit.apply()
                        revision++
                    })
                    Row(Modifier.weight(1f).clickable { opened=if(opened==id) -1 else id },
                        verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title.ifBlank { "Послуга" },style=MaterialTheme.typography.titleMedium)
                            Text(when {
                                amount==null -> "Введи дані"
                                amount.signum()==0 -> "Без нарахувань"
                                bill.paid -> "Оплачено"
                                else -> "До сплати"
                            },style=MaterialTheme.typography.labelMedium,
                                color=if(bill.paid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if(amount!=null) Text("$amount ₴",style=MaterialTheme.typography.titleSmall)
                        Icon(if(opened==id) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            if(opened==id) "Згорнути" else "Розгорнути")
                    }
                }
                if (opened == id) {
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text("Налаштування послуги",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                        IconButton({ deleting=id }) { Icon(Icons.Default.Delete,"Видалити послугу",tint=MaterialTheme.colorScheme.error) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        fun save(k: String, v: String) {
                            val edit = prefs.edit().putString(k,v)
                            if (k.startsWith(prefix)) edit.remove(prefix+"paid")
                            // Freeze inherited values when this month gets its own reading.
                            if (k == prefix + "after" && v.isNotBlank()) {
                                for (part in listOf("before","rate","fee")) {
                                    if (read(part).isNotBlank()) edit.putString(prefix+part,read(part))
                                }
                            }
                            edit.apply()
                            revision++
                        }
                        @Composable fun field(k: String, label: String, value: String, numeric: Boolean = false) {
                            OutlinedTextField(value, { save(k,it) }, Modifier.fillMaxWidth(), singleLine=true,
                                label={ Text(label) },keyboardOptions=KeyboardOptions(
                                    keyboardType=if(numeric) KeyboardType.Decimal else KeyboardType.Text))
                        }
                        field("$id.title","Назва",title)
                        Text("Для фіксованої оплати залиш покази й тариф порожніми.")
                        field(prefix+"before","Попередній показ",read("before"),true)
                        field(prefix+"after","Новий показ",read("after"),true)
                        field(prefix+"rate","Тариф, ₴ за одиницю",read("rate"),true)
                        field(prefix+"fee","Фіксована плата, ₴",read("fee"),true)
                        Text(if(empty) "Введи покази й тариф або фіксовану плату" else if(amount == null) "Перевір числа, тариф і порядок показів" else "Нараховано $amount ₴",
                            style=MaterialTheme.typography.titleMedium)
                        if (amount != null && amount.signum() > 0) {
                            OutlinedButton({
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText(title,amount.toPlainString()))
                            }, Modifier.fillMaxWidth()) { Text("Копіювати суму") }
                        }
                    }
                }
            }
        } }
    }
}

@Composable private fun BillStatsDialog(months:List<Pair<YearMonth,List<MonthlyBill>>>,close:()->Unit) {
    val type=MaterialTheme.typography
    val colors=MaterialTheme.colorScheme
    AlertDialog(onDismissRequest=close,title={Text("Рахунки за 6 місяців")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            val all=months.flatMap { it.second }
            val paid=all.filter { it.paid }.sumOf { it.amount ?: BigDecimal.ZERO }
            val due=all.filterNot { it.paid }.sumOf { it.amount ?: BigDecimal.ZERO }
            if(all.none { it.amount!=null }) Text("Введи покази або фіксовану плату, щоб побачити суми.")
            else {
                Text("Сплачено за період",style=type.labelLarge)
                Text("$paid ₴",style=type.headlineMedium,color=colors.primary)
                Text("Залишилось $due ₴ за введеними даними",style=type.bodySmall)
            }
            for((month,items) in months) {
                HorizontalDivider()
                val charges=items.mapNotNull { it.amount }
                val total=charges.fold(BigDecimal.ZERO,BigDecimal::add)
                val settled=items.filter { it.paid }.sumOf { it.amount ?: BigDecimal.ZERO }
                Text("%02d.%04d".format(month.monthValue,month.year),style=type.titleSmall)
                if(charges.isEmpty()) Text("Немає даних",style=type.bodySmall)
                else {
                    Text("Сплачено $settled ₴ з $total ₴",style=type.bodyMedium)
                    if(total.signum()>0) LinearProgressIndicator(
                        progress={settled.divide(total,4,RoundingMode.HALF_UP).toFloat()},modifier=Modifier.fillMaxWidth())
                    if(charges.size<items.size) Text("Неповні дані",style=type.bodySmall,color=colors.onSurfaceVariant)
                }
            }
        }
    },confirmButton={TextButton(close) { Text("Закрити") }})
}
