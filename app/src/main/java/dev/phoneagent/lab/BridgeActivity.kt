package dev.phoneagent.lab

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import rikka.shizuku.Shizuku
import dev.phoneagent.shellruntime.ShellRuntime
import dev.phoneagent.shellruntime.PairReplyReceiver

private val AgentLight = lightColorScheme(
    primary = Color(0xFF086B58), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F1E9), onPrimaryContainer = Color(0xFF084C40),
    background = Color(0xFFF5F7F6), onBackground = Color(0xFF18221F),
    surface = Color.White, onSurface = Color(0xFF17221F),
    surfaceVariant = Color(0xFFE8EFEB), onSurfaceVariant = Color(0xFF465650),
    outline = Color(0xFF84978F), outlineVariant = Color(0xFFD6E0DB),
    error = Color(0xFFA73436)
)
private val AgentDark = darkColorScheme(
    primary = Color(0xFF88D8BE), onPrimary = Color(0xFF06382C),
    primaryContainer = Color(0xFF174D40), onPrimaryContainer = Color(0xFFCBF5E7),
    background = Color(0xFF101815), onBackground = Color(0xFFE3EEE9),
    surface = Color(0xFF1A2521), onSurface = Color(0xFFE3EEE9),
    surfaceVariant = Color(0xFF273831), onSurfaceVariant = Color(0xFFB6CAC1),
    outline = Color(0xFF84998D), outlineVariant = Color(0xFF364B41),
    error = Color(0xFFFFB4AC)
)

class BridgeActivity : ComponentActivity() {
    private lateinit var storage: BridgeStorage
    private var installedVersion = ""
    private var paired by mutableStateOf(false)
    private var code by mutableStateOf("")
    private var message by mutableStateOf("")
    private var key by mutableStateOf("")
    private var hasApiKey by mutableStateOf(false)
    private var selectedModel by mutableStateOf(BridgeStorage.MODEL_QUALITY)
    private var profile by mutableStateOf(AssistantProfile())
    private var editingProfile by mutableStateOf(false)
    private var profileDraft by mutableStateOf(AssistantProfile())
    private var durationDraft by mutableStateOf("120")
    private var shizukuAvailable by mutableStateOf(false)
    private var shellDialog by mutableStateOf(false)
    private var pairPort by mutableStateOf("")
    private var pairCode by mutableStateOf("")
    private var connectPort by mutableStateOf("")
    private var shellTesting by mutableStateOf(false)
    private var settingsOpen by mutableStateOf(false)
    private var pairingOpen by mutableStateOf(false)
    private var keyOpen by mutableStateOf(false)
    private var confirmArm by mutableStateOf(false)
    private var pendingArm = false

    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == 95) runOnUiThread {
            shizukuAvailable = shizukuReady()
            message = if (result == PackageManager.PERMISSION_GRANTED) "Доступ Shizuku надано." else "Доступ Shizuku не надано."
        }
    }
    private val shizukuReceived = Shizuku.OnBinderReceivedListener {
        runOnUiThread { shizukuAvailable = shizukuReady() }
    }
    private val shizukuDead = Shizuku.OnBinderDeadListener {
        runOnUiThread { shizukuAvailable = false }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startReceiver(pendingArm)
        else { pendingArm = false; message = "Дозволь сповіщення для керування фоновим приймачем." }
    }

    private val pairNotificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) showPairNotification() else message = "Дозволь сповіщення або введи порт і код вручну."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        storage = BridgeStorage(this)
        ShellRuntime.initialize(this)
        installedVersion = packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0)).versionName.orEmpty()
        refreshSetup()
        settingsOpen = !setupComplete()
        pairingOpen = !paired
        keyOpen = !hasApiKey
        Shizuku.addRequestPermissionResultListener(shizukuPermission)
        Shizuku.addBinderReceivedListenerSticky(shizukuReceived)
        Shizuku.addBinderDeadListener(shizukuDead)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) AgentDark else AgentLight) {
                Screen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::storage.isInitialized) { ShellRuntime.initialize(this); refreshSetup() }
    }

    private fun refreshSetup() {
        selectedModel = storage.model()
        profile = storage.profile()
        durationDraft = profile.maxSeconds.toString()
        paired = runCatching { storage.credentials() != null }.getOrDefault(false)
        hasApiKey = runCatching { storage.apiKey() != null }.getOrDefault(false)
        shizukuAvailable = shizukuReady()
    }

    private fun setupComplete() = paired && hasApiKey && (ShellRuntime.binder() != null || shizukuAvailable)

    @Composable
    private fun Screen() {
        val running = BridgeRuntime.running.value
        val runtime = BridgeRuntime.message.value
        val embeddedState by ShellRuntime.state.collectAsState()
        val validTime = durationDraft.toIntOrNull()?.let { it >= CallPolicy.MIN_SECONDS } == true
        val readyToCall = setupComplete() && validTime
        val colors = MaterialTheme.colorScheme
        Surface(modifier = Modifier.fillMaxSize(), color = colors.background) {
            Box(
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 540.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Phone Agent", style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.SemiBold, color = colors.onBackground)
                        Text(installedVersion, style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant)
                    }

                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (running) colors.primaryContainer else colors.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                Box(Modifier.size(9.dp).background(
                                    if (running || readyToCall) colors.primary else colors.outline,
                                    CircleShape
                                ))
                                Text(
                                    when {
                                        running && runtime.startsWith("Online") -> "Приймач онлайн"
                                        running -> "Приймач активний"
                                        readyToCall -> "Готовий до роботи"
                                        else -> "Потрібне налаштування"
                                    },
                                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                    color = if (running) colors.onPrimaryContainer else colors.onSurface
                                )
                            }
                            SelectionContainer {
                                Text(
                                    if (running || !runtime.startsWith("Receiver is stopped")) runtime
                                    else "Запусти приймач, щоб зв’язатися з ChatGPT.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (running) colors.onPrimaryContainer else colors.onSurfaceVariant
                                )
                            }
                            if (running || !runtime.startsWith("Receiver is stopped")) {
                                TextButton(
                                    onClick = {
                                        runCatching {
                                            getSystemService(ClipboardManager::class.java)
                                                ?.setPrimaryClip(ClipData.newPlainText("Phone Agent status", runtime))
                                        }.onSuccess { message = "Статус скопійовано." }
                                            .onFailure { message = "Не вдалося скопіювати статус." }
                                    }
                                ) { Text("Скопіювати статус") }
                            }
                            if (running) {
                                Button(
                                    onClick = { stopService(Intent(this@BridgeActivity, BridgeService::class.java)) },
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                                    shape = RoundedCornerShape(15.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                ) { Text("Зупинити приймач") }
                            } else {
                                Button(
                                    onClick = { confirmArm = true },
                                    enabled = readyToCall,
                                    shape = RoundedCornerShape(15.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
                                ) { Text("Увімкнути AI-дзвінок", fontWeight = FontWeight.SemiBold) }
                                OutlinedButton(
                                    onClick = { requestStart(false) }, enabled = paired,
                                    shape = RoundedCornerShape(15.dp),
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) { Text("Тест підключення (ping)") }
                                Text(
                                    "Один AI-дзвінок · очікування 20 хв · до ${profile.maxSeconds} с",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (message.isNotBlank()) {
                        Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                            Text(message, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }

                    Surface(shape = RoundedCornerShape(22.dp), color = colors.surface, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Дзвінок", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("Модель розмови", style = MaterialTheme.typography.titleSmall)
                            listOf(
                                listOf(VoiceModel.LIVE to "GPT Live 1.1", VoiceModel.CLASSIC to "GPT 1.5"),
                                listOf(VoiceModel.QUALITY to "GPT 2.1", VoiceModel.ECONOMY to "GPT 2.1 mini")
                            ).forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    row.forEach { (option, label) ->
                                        FilterChip(
                                            selected = selectedModel == option.apiName,
                                            enabled = !running,
                                            onClick = {
                                                storage.saveModel(option.apiName)
                                                selectedModel = option.apiName
                                            },
                                            label = { Text(label) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                            Text(
                                VoiceModel.fromApiName(selectedModel).description,
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                            )
                            HorizontalDivider(color = colors.outlineVariant)
                            OutlinedTextField(
                                value = durationDraft,
                                onValueChange = { value ->
                                    durationDraft = value.filter { it in '0'..'9' }
                                    val seconds = durationDraft.toIntOrNull()
                                    if (seconds != null && seconds >= CallPolicy.MIN_SECONDS) {
                                        profile = profile.copy(maxSeconds = seconds)
                                        storage.saveProfile(profile)
                                    }
                                },
                                enabled = !running,
                                label = { Text("Максимальна тривалість, с") },
                                isError = !validTime,
                                supportingText = {
                                    Text(if (!validTime) "Введи додатну кількість секунд."
                                    else "Наприклад, 900 с = 15 хв. Зберігається автоматично.")
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
                            )
                            if (running) Text("Зупини приймач, щоб змінити параметри дзвінка.",
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }

                    Surface(shape = RoundedCornerShape(22.dp), color = colors.surface, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Налаштування", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                TextButton(onClick = { settingsOpen = !settingsOpen }) {
                                    Text(if (settingsOpen) "Згорнути" else "Відкрити")
                                }
                            }
                            StatusRow("ChatGPT", paired, if (paired) "Підключено" else "Не підключено")
                            StatusRow("OpenAI API", hasApiKey, if (hasApiKey) "Ключ збережено" else "Потрібен ключ")
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text("Вбудований shell", style = MaterialTheme.typography.bodyMedium)
                                    Text(if (embeddedState.running) "Активний · UID 2000"
                                        else if (embeddedState.paired) "Сполучено" else "Не налаштовано",
                                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                }
                                TextButton(onClick = { shellDialog = true }, enabled = !running) {
                                    Text(if (embeddedState.running) "Керувати" else "Налаштувати")
                                }
                            }
                            StatusRow("Shizuku (резерв)", shizukuAvailable, if (shizukuAvailable) "Доступ надано" else "Не підключено")

                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(profile.name, style = MaterialTheme.typography.titleSmall)
                                }
                                TextButton(onClick = {
                                    profileDraft = profile
                                    editingProfile = true
                                }, enabled = !running) { Text("Асистент") }
                            }

                            if (settingsOpen) {
                                HorizontalDivider(color = colors.outlineVariant)

                                TextButton(
                                    onClick = { pairingOpen = !pairingOpen },
                                    modifier = Modifier.fillMaxWidth(), enabled = !running
                                ) { Text(if (pairingOpen) "Приховати підключення" else "Налаштувати підключення ChatGPT") }
                                if (pairingOpen) {
                                    OutlinedButton(
                                        onClick = ::openPairing, enabled = !running,
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(if (paired) "Створити нову пару" else "Підключити ChatGPT") }
                                    OutlinedTextField(
                                        value = code, onValueChange = { code = it }, enabled = !running,
                                        label = { Text("Зашифрований код") },
                                        modifier = Modifier.fillMaxWidth(), maxLines = 3,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    Button(
                                        onClick = ::acceptPairing, enabled = code.isNotBlank() && !running,
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("Підтвердити код") }
                                    if (paired) TextButton(
                                        onClick = {
                                            storage.forget(); paired = false; code = ""
                                            message = "Пару видалено локально. Створи нову пару на сайті, щоб відкликати старі дані."
                                        }, enabled = !running, modifier = Modifier.fillMaxWidth()
                                    ) { Text("Видалити локальну пару") }
                                }

                                HorizontalDivider(color = colors.outlineVariant)
                                TextButton(
                                    onClick = {
                                        keyOpen = !keyOpen
                                        if (!keyOpen) key = ""
                                    }, enabled = !running, modifier = Modifier.fillMaxWidth()
                                ) { Text(if (keyOpen) "Приховати ключ API" else "Налаштувати ключ OpenAI") }
                                if (keyOpen) {
                                    Text(
                                        "Ключ шифрується на телефоні й не передається мосту ChatGPT.",
                                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                                    )
                                    OutlinedTextField(
                                        value = key, onValueChange = { key = it }, enabled = !running,
                                        label = { Text("Ключ OpenAI API") }, singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
                                    )
                                    Button(
                                        onClick = {
                                            try {
                                                storage.saveApiKey(key)
                                                key = ""; hasApiKey = true; keyOpen = false
                                                message = "Ключ зашифровано й збережено."
                                            } catch (_: Exception) { message = "Ключ не збережено. Перевір його формат." }
                                        },
                                        enabled = key.isNotBlank() && !running, modifier = Modifier.fillMaxWidth()
                                    ) { Text("Зберегти ключ") }
                                    if (hasApiKey) TextButton(
                                        onClick = { storage.forgetApiKey(); hasApiKey = false; key = ""; message = "Ключ видалено з телефона." },
                                        enabled = !running, modifier = Modifier.fillMaxWidth()
                                    ) { Text("Видалити ключ") }
                                }
                                HorizontalDivider(color = colors.outlineVariant)
                                OutlinedButton(
                                    onClick = ::requestShizuku, enabled = !running,
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Перевірити доступ Shizuku") }
                                TextButton(
                                    onClick = {
                                        runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                                            .onFailure { message = "Не вдалося відкрити системні налаштування батареї." }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Налаштування батареї") }
                            }
                        }
                    }

                    TextButton(
                        onClick = { startActivity(Intent(this@BridgeActivity, MainActivity::class.java)) },
                        enabled = !running, modifier = Modifier.fillMaxWidth()
                    ) { Text("Діагностика телефонного аудіо") }
                }
            }
        }

        if (editingProfile) ProfileDialog()
        if (shellDialog) ShellDialog(embeddedState, running)
        if (confirmArm) AlertDialog(
            onDismissRequest = { confirmArm = false },
            title = { Text("Дозволити один AI-дзвінок?") },
            text = {
                Text("Приймач протягом 20 хвилин очікуватиме на один явно запитаний дзвінок з української SIM. ${profile.name} може розмовляти до ${profile.maxSeconds} с (включно з набором). Можливі витрати оператора й OpenAI API. " +
                    if (profile.askConsent) "Асистент використає твій вступ і запит на згоду."
                    else "Без повторного запиту на згоду: використовуй лише для людей, які вже погодилися на AI-дзвінки.")
            },
            confirmButton = {
                Button(onClick = { confirmArm = false; requestStart(true) }) { Text("Увімкнути") }
            },
            dismissButton = {
                TextButton(onClick = { confirmArm = false }) { Text("Скасувати") }
            }
        )
    }

    private fun showPairNotification() {
        runCatching {
            PairReplyReceiver.show(this)
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
        }.onFailure { message = "Не вдалося відкрити сповіщення. Скористайся ручним сполученням." }
    }

    @Composable
    private fun ShellDialog(state: ShellRuntime.State, running: Boolean) {
        val colors = MaterialTheme.colorScheme
        val disabled = state.busy || running || shellTesting
        val pairPortValue = pairPort.toIntOrNull() ?: 0
        val connectPortValue = connectPort.toIntOrNull() ?: 0
        AlertDialog(
            onDismissRequest = { shellDialog = false; pairCode = "" },
            title = { Text("Вбудований shell") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = RoundedCornerShape(12.dp),
                        color = if (state.running) colors.primaryContainer else colors.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()) {
                        Text(state.message, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium,
                            color = if (state.running) colors.onPrimaryContainer else colors.onSurfaceVariant)
                    }
                    if (!state.running) {
                        Text("1. Сполучення", style = MaterialTheme.typography.titleSmall)
                        Text("У параметрах розробника увімкни Wireless debugging. Сполучення зазвичай потрібне один раз.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = {
                                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                                    pairNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                else showPairNotification()
                            }, enabled = !disabled, modifier = Modifier.fillMaxWidth()
                        ) { Text("Сполучити через сповіщення") }
                        Text("У системному діалозі «Сполучити пристрій за кодом» введи в нашому сповіщенні порт і 6 цифр коду через пробіл.",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = pairPort, onValueChange = { pairPort = it.filter(Char::isDigit).take(5) },
                                label = { Text("Порт") }, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, enabled = !disabled)
                            OutlinedTextField(value = pairCode, onValueChange = { pairCode = it.filter(Char::isDigit).take(6) },
                                label = { Text("Код") }, modifier = Modifier.weight(1f),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, enabled = !disabled)
                        }
                        TextButton(onClick = {
                            ShellRuntime.pair(this@BridgeActivity, pairPortValue, pairCode)
                            pairCode = ""
                        }, enabled = !disabled && pairPortValue in 1024..65535 && pairCode.length == 6) { Text("Сполучити вручну") }
                        HorizontalDivider(color = colors.outlineVariant)
                        Text("2. Запуск", style = MaterialTheme.typography.titleSmall)
                        Text("Повернись на головний екран Wireless debugging. Візьми порт із «IP-адреса та порт» (це інший порт).",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = connectPort, onValueChange = { connectPort = it.filter(Char::isDigit).take(5) },
                            label = { Text("Порт підключення") }, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, enabled = !disabled)
                        Button(onClick = { ShellRuntime.start(this@BridgeActivity, connectPortValue) },
                            enabled = !disabled && state.paired && connectPortValue in 1024..65535,
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text("Запустити shell") }
                    } else {
                        Text("Shell-процес запущено з UID 2000. Можна вимкнути Wireless debugging і залишити Phone Agent.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = {
                            val binder = ShellRuntime.binder() ?: return@OutlinedButton
                            shellTesting = true
                            Thread({
                                val result = runCatching { IAgentCall.Stub.asInterface(binder).preflight() }
                                    .getOrElse { it.javaClass.simpleName }
                                runOnUiThread { shellTesting = false; message = "Embedded call readiness: $result"; shellDialog = false }
                            }, "phone-agent-embedded-preflight").start()
                        }, enabled = !disabled, modifier = Modifier.fillMaxWidth()) { Text("Перевірити телефонний доступ") }
                        OutlinedButton(onClick = { ShellRuntime.stop { IAgentCall.Stub.asInterface(it).destroy() } },
                            enabled = !disabled, modifier = Modifier.fillMaxWidth()) { Text("Зупинити shell") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { shellDialog = false; pairCode = "" }) { Text("Готово") } }
        )
    }

    @Composable
    private fun ProfileDialog() {
        val colors = MaterialTheme.colorScheme
        AlertDialog(
            onDismissRequest = { editingProfile = false },
            title = { Text("Асистент") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = profileDraft.name, onValueChange = { profileDraft = profileDraft.copy(name = it.take(40)) },
                        label = { Text("Ім’я") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Text("Голос", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("marin" to "Marin", "cedar" to "Cedar").forEach { (voice, label) ->
                            FilterChip(selected = profileDraft.voice == voice,
                                onClick = { profileDraft = profileDraft.copy(voice = voice) },
                                label = { Text(label) })
                        }
                    }
                    OutlinedTextField(
                        value = profileDraft.style, onValueChange = { profileDraft = profileDraft.copy(style = it.take(800)) },
                        label = { Text("Стиль спілкування") }, minLines = 3, maxLines = 5,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = profileDraft.opening, onValueChange = { profileDraft = profileDraft.copy(opening = it) },
                        label = { Text("Повний текст привітання") },
                        placeholder = { Text("Привіт! Я AI-помічник Кирила.") },
                        supportingText = { Text("{name} — підставить ім’я асистента. Можна залишити порожнім.") },
                        minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
                    )
                    if (profileDraft.opening.contains("{name}"))
                        Text(profileDraft.intro(), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    HorizontalDivider(color = colors.outlineVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Запитувати згоду", style = MaterialTheme.typography.titleSmall)
                            Text(if (profileDraft.askConsent) "Перед початком розмови." else "Без повторного запиту, якщо людина вже погодилась.",
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        Switch(checked = profileDraft.askConsent,
                            onCheckedChange = { profileDraft = profileDraft.copy(askConsent = it) })
                    }
                    if (profileDraft.askConsent) OutlinedTextField(
                        value = profileDraft.consentPrompt,
                        onValueChange = { profileDraft = profileDraft.copy(consentPrompt = it.take(160)) },
                        label = { Text("Запит на згоду") },
                        singleLine = false, minLines = 1, maxLines = 3, modifier = Modifier.fillMaxWidth(),
                        isError = profileDraft.consentPrompt.isBlank(), shape = RoundedCornerShape(12.dp)
                    )
                }
            },
            confirmButton = {
                Button(enabled = profileDraft.name.isNotBlank() &&
                    (!profileDraft.askConsent || profileDraft.consentPrompt.isNotBlank()), onClick = {
                    profile = profileDraft.copy(maxSeconds = profile.maxSeconds).normalized()
                    storage.saveProfile(profile)
                    editingProfile = false
                    message = "Налаштування асистента збережено."
                }) { Text("Зберегти") }
            },
            dismissButton = { TextButton(onClick = { editingProfile = false }) { Text("Скасувати") } }
        )
    }

    @Composable
    private fun StatusRow(label: String, ready: Boolean, status: String) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Surface(
                shape = RoundedCornerShape(50),
                color = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    status, Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    color = if (ready) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }

    private fun shizukuReady() = runCatching {
        Shizuku.pingBinder() && Shizuku.getUid() == 2000 &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun requestShizuku() {
        message = try {
            when {
                !Shizuku.pingBinder() -> "Спочатку запусти Shizuku через Wireless debugging."
                Shizuku.getUid() != 2000 -> "Потрібен режим ADB Shell (не root)."
                shizukuReady() -> "Доступ Shizuku вже надано."
                Shizuku.shouldShowRequestPermissionRationale() -> "Дозволь доступ у застосунку Shizuku."
                else -> { Shizuku.requestPermission(95); "Підтвердь запит Shizuku." }
            }
        } catch (_: Exception) { "Shizuku недоступний." }
        shizukuAvailable = shizukuReady()
    }

    private fun openPairing() {
        try {
            val uri = Uri.parse(storage.beginPairing())
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            message = "Підтвердь сполучення на сайті та скопіюй сюди зашифрований код."
        } catch (_: Exception) { message = "Не вдалося відкрити сторінку підключення." }
    }

    private fun acceptPairing() {
        try {
            storage.acceptPairing(code); code = ""; paired = true; pairingOpen = false
            message = "ChatGPT підключено."
        } catch (_: Exception) { message = "Код не підійшов. Створи нове посилання для сполучення." }
    }

    private fun requestStart(arm: Boolean) {
        refreshSetup()
        if (!paired || (arm && !setupComplete())) {
            settingsOpen = true
            message = "Заверши підключення ChatGPT, ключа API та shell-доступу."
            return
        }
        pendingArm = arm
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else startReceiver(arm)
    }

    private fun startReceiver(arm: Boolean) {
        pendingArm = false
        refreshSetup()
        // Fail closed if setup changed while the Android notifications dialog was open.
        if (!paired || (arm && !setupComplete())) {
            settingsOpen = true
            message = "Змінились налаштування. Перевір підключення."
            return
        }
        try {
            startForegroundService(Intent(this, BridgeService::class.java).putExtra(BridgeService.ENABLE_CALLS, arm))
            message = ""; settingsOpen = false; key = ""
        } catch (_: Exception) { message = "Не вдалося запустити приймач. Відкрий застосунок і повтори." }
    }

    override fun onDestroy() {
        key = ""; code = ""
        Shizuku.removeRequestPermissionResultListener(shizukuPermission)
        Shizuku.removeBinderReceivedListener(shizukuReceived)
        Shizuku.removeBinderDeadListener(shizukuDead)
        super.onDestroy()
    }
}
