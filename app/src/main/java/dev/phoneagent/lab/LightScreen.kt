package dev.phoneagent.lab

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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

@Composable internal fun LightSettings(control:LightControl,activity:BridgeActivity,paired:Boolean,connect:()->Unit) {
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
    val pending by control.pending.collectAsStateWithLifecycle()
    if(ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if(ui.hint.isNotBlank()) Text(ui.hint,color=if(ui.problem) colors.error else colors.primary,style=type.bodyMedium)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Smart Life через мобільну мережу",style=type.titleSmall)
            Text(if(mobile) "Лише Tuya · використовує мобільні дані навіть при Wi-Fi" else "Вимкнено · використовується мережа телефона",style=type.bodySmall)
        }
        Switch(mobile,{ value ->
            control.setMobile(value)
            if(ui.paired) work { control.run() }
        },enabled=!ui.busy && pending.isEmpty())
    }
    if(!ui.paired) {
        Panel {
            Text("Smart Life",style=type.headlineSmall,fontWeight=FontWeight.Bold)
            if(token==null) {
                Text("Відкрий Smart Life → Профіль → Налаштування → Обліковий запис і безпека. Скопіюй User Code.")
                OutlinedTextField(code,{code=it.trim()},Modifier.fillMaxWidth(),label={ Text("Код користувача") },
                    singleLine=true,visualTransformation=PasswordVisualTransformation())
                Text("Запит у Smart Life відображатиметься як Home Assistant. Цей спосіб входу дає доступ до акаунта. Personal Agent обробляє світильники й термостати, сесія зберігається на телефоні.",style=type.bodySmall)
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
    val collecting by control.usage.enabled.collectAsStateWithLifecycle()
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Статистика світла",Modifier.weight(1f),style=type.titleMedium)
            Switch(collecting,{ on -> work { control.usage.setEnabled(on) } })
        }
        Text("Перевірка стану у фоні орієнтовно кожні 15 хв через обрану мережу. Вимкнення зупинить збір. Добові підсумки зберігаються на телефоні до року.",style=type.bodySmall)
        TextButton({ confirm="usage" }) { Text("Очистити статистику світла") }
    }
    var details by remember { mutableStateOf(false) }
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Керування світлом з ChatGPT",style=type.titleMedium)
                Text(if(enabled) connection else "Доступ до світла вимкнено",style=type.bodySmall)
            }
            if(paired || enabled) Switch(enabled,{ activity.toggleHome(it,true) })
            else TextButton(connect) { Text("Підключити") }
        }
        Text("Дозволяє читати назви й стан світильників та керувати ними через фоновий приймач.",style=type.bodySmall)
    }
    if(ui.lamps.isNotEmpty()) {
        TextButton({ details=!details }) { Text(if(details) "Сховати діагностику" else "Діагностика світла") }
        if(details) Panel {
            ui.lamps.forEach {
                Text(it.name,style=type.titleSmall)
                Text(it.diagnostic,style=type.bodySmall)
            }
            TextButton({ work { control.run() } },enabled=!ui.busy) { Text("Перевірити ще раз") }
        }
    }
    TextButton({confirm="forget"},enabled=!ui.busy && pending.isEmpty()) { Text("Від’єднати Smart Life",color=colors.error) }
    if(confirm=="usage") {
        AlertDialog(onDismissRequest={confirm=""},title={Text("Очистити статистику світла?")},
            text={Text("Усі збережені підсумки світла буде видалено.")},
            confirmButton={TextButton({ confirm=""; work { control.usage.erase() } }) {Text("Очистити")}},
            dismissButton={TextButton({confirm=""}) {Text("Скасувати")}})
    } else if(confirm=="forget") {
        AlertDialog(onDismissRequest={confirm=""},title={Text("Від’єднати Smart Life?")},
            text={Text("Сесію буде видалено з телефона. Для відкликання доступу перевір авторизації у Smart Life.")},
            confirmButton={TextButton({
                confirm=""
                activity.toggleHome(false,true)
                work { control.reset() }
            }) {Text("Від’єднати")}},
            dismissButton={ TextButton({confirm=""}) {Text("Скасувати")} })
    }
}

@Composable internal fun LightScreen(control:LightControl, settings:()->Unit) {
    val ui by control.ui.collectAsStateWithLifecycle()
    val pending by control.pending.collectAsStateWithLifecycle()
    val failures by control.failures.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun refresh() {
        scope.launch(Dispatchers.IO) {
            if (!control.run().problem) control.failures.value = emptyMap()
        }
    }
    if (!ui.paired) {
        Button(settings,Modifier.fillMaxWidth()) { Text("Підключити Smart Life") }
        return
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!ui.busy && pending.isEmpty() && (ui.lamps.none { it.online } || System.currentTimeMillis()-ui.at>10000)) refresh()
    }
    RefreshRooms("Яскравість",ui.at,ui.busy && pending.isEmpty(),!ui.busy && pending.isEmpty(),{ refresh() }) {
        if (ui.lamps.isEmpty() && !ui.busy && !ui.problem) Text("Світильників не знайдено")
        RoomGrid(ui.lamps.sortedBy { it.name }, { MaterialTheme.colorScheme.surface }, padded=false) { lamp ->
            key(lamp.id) {
                Dimmer(lamp,pending[lamp.id]) { control.dim(lamp.id,it) }
            }
        }
        failures.forEach { (id,message) ->
            val name = ui.lamps.find { it.id==id }?.name.orEmpty()
            Text(if (message.startsWith(name)) message else "$name · $message",color=MaterialTheme.colorScheme.error)
        }
        if (ui.problem && ui.hint !in failures.values && pending.isEmpty()) Text(ui.hint,color=MaterialTheme.colorScheme.error)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun RefreshRooms(title:String,at:Long,refreshing:Boolean,canRefresh:Boolean,
    refresh:()->Unit,content:@Composable ColumnScope.()->Unit) {
    PullToRefreshBox(isRefreshing=refreshing,onRefresh={ if(canRefresh) refresh() },modifier=Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=24.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().semantics {
                if(canRefresh) customActions=listOf(CustomAccessibilityAction("Оновити") { refresh();true })
            },verticalAlignment=Alignment.CenterVertically) {
                Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                if(at>0) Text("Оновлено "+DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at)),
                    style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }

}

@Composable internal fun <T> RoomGrid(items:List<T>, background:@Composable (T)->Color, tileModifier:@Composable (T)->Modifier={Modifier}, padded:Boolean=true, tile:@Composable (T)->Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 298.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.35f) 2 else 1
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
            items.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    row.forEach { item ->
                        Surface(Modifier.weight(1f).fillMaxHeight(),shape=RoundedCornerShape(20.dp),color=background(item),contentColor=MaterialTheme.colorScheme.onSurface) {
                            val inner=tileModifier(item)
                            Column(if(padded) inner.padding(horizontal=14.dp,vertical=12.dp) else inner) { tile(item) }
                        }
                    }
                    if (row.size<columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable private fun Dimmer(lamp:Lamp, pending:Int?, send:(Int)->Unit) {
    var drag by remember(lamp.id,lamp.canDim()) { mutableStateOf<Float?>(null) }
    val value = drag ?: pending?.toFloat() ?: ((lamp.level?:10)/10f).coerceIn(1f,100f)
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val accent = roomAccent(lamp.name)
    // Keep the room colour in sync with the finger, the pending value and the device readback.
    val tint=roomGradient(lamp.name,lamp.canDim(),value/100f)
    Column(Modifier.fillMaxSize().background(tint).padding(horizontal=14.dp,vertical=12.dp)) {
        RoomName(lamp.name,lamp.canDim())
        if (lamp.canDim()) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("${value.roundToInt()}%",style=type.headlineSmall,color=accent)
                if (pending!=null) CircularProgressIndicator(Modifier.size(14.dp),strokeWidth=2.dp)
            }
            Slider(value,{ drag=it },Modifier.fillMaxWidth().semantics { contentDescription="Яскравість · ${lamp.name}" },
                colors=SliderDefaults.colors(thumbColor=accent,activeTrackColor=accent,inactiveTrackColor=accent.copy(alpha=.18f)),valueRange=1f..100f,onValueChangeFinished={
                    drag?.let { send(it.roundToInt()) }
                    drag=null
                })
        } else {
            Box(Modifier.heightIn(min=76.dp),contentAlignment=Alignment.CenterStart) {
                Text(when {
                    lamp.conflict -> "Вимкнено"
                    lamp.unknown -> "Стан невідомий"
                    !lamp.online -> "Офлайн"
                    !lamp.on -> "Вимкнено"
                    lamp.mode!="white" -> "Обери білий режим у Smart Life"
                    else -> "Яскравість недоступна"
                },style=type.bodyMedium,color=colors.onSurfaceVariant)
            }
        }
    }
}

@Composable internal fun roomAccent(name:String):Color {
    val palette = listOf(0xff006894,0xff985000,0xff007057,0xffad3454,0xff6144b3,0xff4058af)
    val index = when(name.trim().lowercase()) {
        "ванна","ванна кімната" -> 0
        "вітальня" -> 1
        "кабінет" -> 2
        "гардероб","гардеробна" -> 3
        "спальня" -> 4
        "коридор" -> 5
        else -> Math.floorMod(name.hashCode(),palette.size)
    }
    val base = Color(palette[index])
    return if (MaterialTheme.colorScheme.surface.luminance()<.5f) lerp(base,Color.White,.52f) else base
}

@Composable internal fun roomSurface(name:String,active:Boolean):Color {
    val surface = MaterialTheme.colorScheme.surface
    return if (active) roomAccent(name).copy(alpha=.12f).compositeOver(surface)
        else Color.Gray.copy(alpha=.14f).compositeOver(surface)
}

@Composable internal fun RoomName(name:String,active:Boolean) {
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(10.dp).background(if(active) roomAccent(name) else Color.Gray, RoundedCornerShape(5.dp)))
        Text(name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,
            color=if(active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable internal fun roomGradient(name:String,active:Boolean,intensity:Float=1f):Brush {
    val colors=MaterialTheme.colorScheme
    val amount=intensity.coerceIn(0f,1f)
    val neutral=colors.surfaceContainerHigh
    if(!active) return Brush.linearGradient(listOf(neutral,colors.surfaceContainer))
    val accent=roomAccent(name)
    val shade=lerp(neutral,colors.surface,amount)
    // The saturated end sits away from the room title and the reading.
    val start=accent.copy(alpha=.025f+.07f*amount).compositeOver(shade)
    val end=accent.copy(alpha=.055f+.27f*amount).compositeOver(shade)
    return Brush.linearGradient(listOf(start,end))
}

@Composable internal fun HomeModeSelector(
    first:String,second:String,secondSelected:Boolean,
    firstEnabled:Boolean,secondEnabled:Boolean,select:(Boolean)->Unit
) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(colors.surfaceVariant,RoundedCornerShape(16.dp)).padding(4.dp)
        .selectableGroup().height(IntrinsicSize.Min)) {
        listOf(first,second).forEachIndexed { index,label ->
            val chosen=secondSelected==(index==1)
            val enabled=if(index==0) firstEnabled else secondEnabled
            Surface(onClick={ select(index==1) },enabled=enabled,shape=RoundedCornerShape(13.dp),
                color=if(chosen) colors.primary else colors.surfaceVariant,
                contentColor=when {
                    chosen -> colors.onPrimary
                    enabled -> colors.onSurfaceVariant
                    else -> colors.onSurfaceVariant.copy(alpha=.45f)
                },
                modifier=Modifier.weight(1f).fillMaxHeight().semantics { selected=chosen }) {
                Box(Modifier.heightIn(min=48.dp).padding(horizontal=4.dp),contentAlignment=Alignment.Center) {
                    Text(label,style=MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
