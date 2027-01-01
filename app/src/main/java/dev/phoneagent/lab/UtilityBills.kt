package dev.phoneagent.lab

import android.content.*
import android.net.Uri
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
import java.util.Base64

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

internal fun paymentLink(name: String, iban: String, code: String, purpose: String, amount: BigDecimal): String? {
    if (!iban.matches(Regex("UA[0-9]{27}")) || !code.matches(Regex("[0-9]{8}"))) return null
    val digits = iban.drop(4) + "3010" + iban.substring(2,4)
    if (digits.fold(0) { r, c -> (10*r + c.digitToInt()) % 97 } != 1) return null
    if (name.isBlank() || purpose.isBlank() || name.length > 70 || purpose.length > 140 ||
        (name + purpose).any { it.isISOControl() } || amount.signum() <= 0 || amount.scale() != 2 ||
        amount.toPlainString().length > 12) return null
    val payload = listOf("BCD","002","1","UCT","",name,iban,"UAH" + amount.toPlainString(),
        code,"","",purpose,"").joinToString("\n")
    val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())
    return "https://bank.gov.ua/qr/$encoded".takeIf { encoded.length <= 475 }
}

@Composable
internal fun UtilityBills() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("utility_bills", Context.MODE_PRIVATE) }
    var period by rememberSaveable { mutableStateOf(YearMonth.now().minusMonths(1).toString()) }
    val month = YearMonth.parse(period)
    var count by remember { mutableIntStateOf(prefs.getInt("count",5)) }
    var opened by rememberSaveable { mutableIntStateOf(-1) }
    var revision by remember { mutableIntStateOf(0) }
    val defaults = listOf("Електроенергія","Вода","Газ","Доставка газу","ОСББ")
    val values = remember(period,count,revision) { prefs.all }
    fun get(key: String, fallback: String = "") = values[key] as? String ?: fallback
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ period = month.minusMonths(1).toString() }) { Text("‹ Назад") }
            Text(period, Modifier.padding(top=12.dp))
            TextButton({ period = month.plusMonths(1).toString() }, enabled = month < YearMonth.now()) { Text("Далі ›") }
        }
        var total = BigDecimal.ZERO
        var calculated = 0
        repeat(count) { id ->
            val prefix = "$id.$period."
            fun read(field: String) = get(prefix + field, when(field) {
                "before" -> get("$id." + month.minusMonths(1) + ".after")
                "rate","fee" -> get("$id." + month.minusMonths(1) + "." + field)
                else -> ""
            })
            val title = get("$id.title", defaults.getOrNull(id) ?: "Послуга " + (id+1))
            val empty = listOf("before","after","rate","fee").all { read(it).isBlank() }
            val amount = billAmount(read("before"),read("after"),read("rate"),read("fee"))
            if (amount != null) {
                total += amount
                calculated++
            }
            Card(Modifier.fillMaxWidth()) {
                TextButton({ opened = if (opened == id) -1 else id }, Modifier.fillMaxWidth()) {
                    Text(title.ifBlank { "Послуга" },Modifier.weight(1f))
                    Text((amount?.let { "$it ₴" } ?: "Ввести") + if (opened == id) "  −" else "  +")
                }
                if (opened == id) key(id,period) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        fun save(k: String, v: String) {
                            val edit = prefs.edit().putString(k,v)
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
                        Text("Реквізити для всіх місяців",style=MaterialTheme.typography.labelLarge)
                        field("$id.name","Отримувач",get("$id.name"))
                        field("$id.iban","IBAN",get("$id.iban"))
                        field("$id.code","ЄДРПОУ",get("$id.code"))
                        field("$id.purpose","Призначення з особовим рахунком",get("$id.purpose"))
                        Text("Встав {month} для автоматичної підстановки місяця.")
                        val name = get("$id.name").trim()
                        val iban = get("$id.iban").replace(" ","").uppercase()
                        val code = get("$id.code").trim()
                        val purpose = get("$id.purpose").replace("{month}",period).trim()
                        val link = amount?.let { paymentLink(name,iban,code,purpose,it) }
                        if(link == null) Text("Для переходу перевір суму, IBAN, 8 цифр ЄДРПОУ, назву й призначення.")
                        else {
                            var failed by remember(link) { mutableStateOf(false) }
                            Text("Звір із платіжкою. Натисни на поле, щоб скопіювати.")
                            listOf(name,iban,code,purpose,amount!!.toPlainString()).forEach { value ->
                                Text(value, Modifier.fillMaxWidth().clickable {
                                    context.getSystemService(ClipboardManager::class.java)
                                        ?.setPrimaryClip(ClipData.newPlainText("Платіж",value))
                                }.padding(vertical=6.dp))
                            }
                            Button({
                                failed = runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link))
                                        .setPackage("ua.raiffeisen.myraif"))
                                }.isFailure
                            },Modifier.fillMaxWidth()) { Text("Перейти в MyRaif · $amount ₴") }
                            if(failed) Text("MyRaif не відкрив посилання. Скопіюй поля для платежу за IBAN.")
                        }
                    }
                }
            }
        }
        Text("Разом за $calculated з $count послуг · $total ₴",style=MaterialTheme.typography.titleMedium)
        TextButton({
            opened = count
            count++
            prefs.edit().putInt("count",count).apply()
        }) { Text("+ Додати послугу") }
        Text("Дані зберігаються на пристрої. Покази постачальникам не передаються. Перевір і підтвердь платіж у банку.")
    }
}
