package dev.phoneagent.lab

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.*

@Composable internal fun LightScreen(control:LightControl,activity:BridgeActivity,paired:Boolean,connect:()->Unit) {
    val ui by control.ui.collectAsStateWithLifecycle()
    val enabled by HomeReceiver.lightEnabled.collectAsStateWithLifecycle()
    val connection by HomeReceiver.label.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    fun work(action:()->Unit) { scope.launch(Dispatchers.IO) { action() } }
    val colors=MaterialTheme.colorScheme
    val type=MaterialTheme.typography
    var code by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val mobile by control.mobile.collectAsStateWithLifecycle()
    val token=ui.qr
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if(ui.paired && !ui.busy && (ui.lamps.none { it.online } || System.currentTimeMillis()-ui.at>10000)) work { control.run() }
    }
    if(ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if(ui.hint.isNotBlank()) Text(ui.hint,color=if(ui.problem) colors.error else colors.primary,style=type.bodyMedium)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Світло через мобільну мережу",style=type.titleSmall)
            Text(if(mobile) "Лише Tuya · використовує мобільні дані навіть при Wi-Fi" else "Вимкнено · використовується мережа телефона",style=type.bodySmall)
        }
        Switch(mobile,{ value ->
            control.setMobile(value)
            if(ui.paired) work { control.run() }
        },enabled=!ui.busy)
    }
    if(!ui.paired) {
        Panel {
            Text("Smart Life",style=type.headlineSmall,fontWeight=FontWeight.Bold)
            if(token==null) {
                Text("Відкрий Smart Life → Профіль → Налаштування → Обліковий запис і безпека. Скопіюй User Code.")
                OutlinedTextField(code,{code=it.trim()},Modifier.fillMaxWidth(),label={ Text("Код користувача") },
                    singleLine=true,visualTransformation=PasswordVisualTransformation())
                Text("Запит у Smart Life відображатиметься як Home Assistant. Цей спосіб входу дає доступ до акаунта. Personal Agent обробляє лише світильники, сесія зберігається на телефоні.",style=type.bodySmall)
                Button({work { control.begin(code) }},Modifier.fillMaxWidth().heightIn(min=52.dp),enabled=!ui.busy && code.isNotBlank()) { Text("Створити QR-код") }
            } else {
                Text("Зроби скриншот. У Smart Life натисни + → Сканувати, вибери його з галереї й підтвердь вхід.")
                val qr=remember(token) {
                    val bits=QRCodeWriter().encode("tuyaSmart--qrLogin?token=$token",BarcodeFormat.QR_CODE,640,640)
                    val pixels=IntArray(640*640) { if(bits[it%640,it/640]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
                    Bitmap.createBitmap(pixels,640,640,Bitmap.Config.ARGB_8888).asImageBitmap()
                }
                Image(qr,"QR-код входу Smart Life",Modifier.size(240.dp).align(Alignment.CenterHorizontally))
                Text("Повернись сюди після підтвердження. Не пересилай QR-код. Після входу видали скриншот.",style=type.bodySmall)
                Button({work { control.finish() }},Modifier.fillMaxWidth(),enabled=!ui.busy) { Text("Перевірити вхід") }
                TextButton({work { control.reset() }},enabled=!ui.busy) { Text("Почати знову") }
            }
        }
        return
    }
    var details by remember { mutableStateOf(false) }
    val unknown=ui.lamps.count { it.unknown }
    val online=ui.lamps.filter { it.online }
    val lit=online.count { it.on }
    Panel(true) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if(online.isEmpty()) "Немає підтверджених даних" else "Світиться · $lit із ${online.size}",style=type.headlineSmall,fontWeight=FontWeight.SemiBold)
                Text("Офлайн · ${ui.lamps.size-online.size-unknown}"+(if(unknown>0) " · Невідомо · $unknown" else "")+if(ui.at>0) "     Оновлено ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ui.at))}" else "",style=type.labelMedium)
            }
            IconButton({work { control.run() }},enabled=!ui.busy) { Icon(Icons.Default.Refresh,"Оновити світильники") }
        }
        OutlinedButton({confirm="off"},Modifier.fillMaxWidth(),enabled=!ui.busy && lit>0) { Text("Вимкнути все доступне світло") }
    }
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Керування з ChatGPT",style=type.titleMedium)
                Text(if(enabled) connection else "Доступ до світла вимкнено",style=type.bodySmall)
            }
            if(paired || enabled) Switch(enabled,{ activity.toggleHome(it,true) })
            else TextButton(connect) { Text("Підключити") }
        }
        Text("Дозволяє читати назви й стан світильників та керувати ними через фоновий приймач.",style=type.bodySmall)
    }
    if(ui.lamps.isNotEmpty()) {
        TextButton({ details=!details }) { Text(if(details) "Сховати діагностику" else "Діагностика зв’язку") }
        if(details) Panel {
            ui.lamps.forEach {
                Text(it.name,style=type.titleSmall)
                Text(it.diagnostic,style=type.bodySmall)
            }
            TextButton({ work { control.run() } },enabled=!ui.busy) { Text("Перевірити ще раз") }
        }
    }
    if(ui.lamps.isEmpty() && !ui.busy && !ui.problem) Text("Світильників не знайдено. Перевір акаунт Smart Life.")
    ui.lamps.forEach { lamp -> key(lamp.id) {
        LampPanel(lamp,!ui.busy) { op,value ->
            work { control.run(op,value=value,id=lamp.id) }
        }
    }}
    if(online.size<ui.lamps.size) Text("Якщо світильник офлайн, перевір настінний вимикач і Wi-Fi, потім онови список.",style=type.bodySmall)
    TextButton({confirm="forget"},enabled=!ui.busy) { Text("Від’єднати Smart Life",color=colors.error) }
    if(confirm.isNotEmpty()) {
        val off=confirm=="off"
        AlertDialog(onDismissRequest={confirm=""},title={Text(if(off) "Вимкнути світло?" else "Від’єднати Smart Life?")},
            text={Text(if(off) "Зараз увімкнено: "+online.filter { it.on }.joinToString { it.name }+". Офлайн-пристрої буде пропущено."
                else "Сесію буде видалено з телефона. Для відкликання доступу перевір авторизації у Smart Life.")},
            confirmButton={TextButton({
                confirm=""
                if(off) work { control.run("off",all=true) }
                else { activity.toggleHome(false,true);work { control.reset() } }
            }) {Text(if(off) "Вимкнути" else "Від’єднати")}},
            dismissButton={ TextButton({confirm=""}) {Text("Скасувати")} })
    }
}

@Composable private fun LampPanel(lamp:Lamp,enabled:Boolean,send:(String,Int)->Unit) {
    val colors=MaterialTheme.colorScheme
    val active=lamp.online && lamp.on
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(40.dp).background(if(active) Color(0xffffe8b1) else colors.surfaceVariant,CircleShape),contentAlignment=Alignment.Center) {
                Icon(Icons.Default.Star,null,tint=if(active) Color(0xff865300) else colors.onSurfaceVariant)
            }
            Column(Modifier.weight(1f)) {
                Text(lamp.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                Text(when {
                    lamp.conflict -> "Список і деталі не збігаються"
                    lamp.unknown -> "Стан невідомий"
                    !lamp.online -> "Офлайн"
                    !lamp.on -> "Вимкнено"
                    lamp.mode=="white" -> "Біле світло"
                    lamp.mode=="colour" -> "Кольорове світло"
                    else -> "Увімкнено"
                },style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
            }
            if(lamp.online) Switch(lamp.on,{ send(if(it) "on" else "off",0) },
                Modifier.semantics { contentDescription=lamp.name },enabled=enabled)
        }
        if(lamp.conflict) {
            Text("Перевір настінний вимикач. Можна надіслати команду вручну. Групові команди цю кімнату пропускають.",style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton({send("on",0)},Modifier.weight(1f),enabled=enabled) { Text("Увімкнути") }
                OutlinedButton({send("off",0)},Modifier.weight(1f),enabled=enabled) { Text("Вимкнути") }
            }
            if(lamp.mode=="white" && lamp.level!=null) {
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(30,60,100).forEach { n ->
                        OutlinedButton({send("brightness",n)},Modifier.weight(1f),enabled=enabled) { Text("$n%") }
                    }
                }
            }
        }
        if(active && lamp.mode=="white") {
            lamp.level?.let { LightLevel("Яскравість",it,1,enabled) { send("brightness",it) } }
            lamp.warmth?.let { LightLevel("Тепле → холодне",it,0,enabled) { send("temperature",it) } }
        }
        if(active && lamp.rgb) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                listOf(-1 to "Білий",0 to "Червоний",35 to "Бурштин",135 to "Зелений",215 to "Синій",280 to "Фіолетовий").forEach { (h,name) ->
                    IconButton({ if(h<0) send("white",0) else send("hue",h) },Modifier.weight(1f).semantics {contentDescription=name},enabled=enabled) {
                        Box(Modifier.size(28.dp).background(if(h<0) Color.White else Color.hsv(h.toFloat(),.9f,.94f),CircleShape)
                            .border(1.dp,colors.outlineVariant,CircleShape))
                    }
                }
            }
        }
    }
}
@Composable private fun LightLevel(label:String,raw:Int,min:Int,enabled:Boolean,change:(Int)->Unit) {
    var value by remember(raw,enabled) { mutableFloatStateOf((raw/10f).coerceIn(min.toFloat(),100f)) }
    Column {
        Row {
            Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
            Text("${value.roundToInt()}%",style=MaterialTheme.typography.labelLarge)
        }
        Slider(value,{value=it},Modifier.semantics {contentDescription=label},enabled=enabled,
            valueRange=min.toFloat()..100f,onValueChangeFinished={change(value.roundToInt())})
    }
}
