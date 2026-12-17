package dev.phoneagent.lab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.phoneagent.diagnostics.*
import dev.phoneagent.domain.*
import dev.phoneagent.shellruntime.ShellRuntime
import java.text.DateFormat
import java.util.Date

private enum class Page(val title: String) {
    HOME("Phone Agent"), SETTINGS("Налаштування"), CONNECT("Підключення"),
    PHONE("Доступ до телефону"), ASSISTANT("Асистент"), DIAGNOSTICS("Діагностика"), HISTORY("Історія")
}

@Composable
fun AgentScreens(vm: AgentViewModel, activity: BridgeActivity) {
    val setup by vm.state.collectAsStateWithLifecycle()
    val receiver by BridgeRuntime.state.collectAsStateWithLifecycle()
    val shell by ShellRuntime.state.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    val goBack = { page = if (page == Page.SETTINGS) Page.HOME else Page.SETTINGS }
    val blocked = receiver.running || setup.testing
    val ready = setup.paired && setup.hasKey && shell.running
    var confirm by remember { mutableStateOf(false) }
    BackHandler(page != Page.HOME) { goBack() }
    LaunchedEffect(receiver.running) { if (!receiver.running) vm.refresh() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 20.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (page != Page.HOME) TextButton(onClick = goBack) { Text("←") }
                    Text(page.title, Modifier.weight(1f), style = if (page == Page.HOME)
                        MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    if (page == Page.HOME) TextButton(onClick = { page = Page.SETTINGS }) { Text("Налаштування") }
                }
                key(page) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        when (page) {
                            Page.HOME -> {
                                Panel(active = receiver.online) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Box(Modifier.size(10.dp).background(if (receiver.online || ready)
                                            MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                                        Text(when {
                                            receiver.online && receiver.armed -> "На зв’язку"
                                            receiver.running -> "Приймач активний"
                                            ready -> "Готовий до підключення"
                                            else -> "Потрібне налаштування"
                                        }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                                    }
                                    Text(if (receiver.running || ready) receiver.message else "Заверши підключення, щоб асистент міг телефонувати.",
                                        style = MaterialTheme.typography.bodyMedium)
                                    if (receiver.running) Primary("Зупинити", { activity.stopReceiver() }, error = true)
                                    else Primary(if (ready) "Підключитися" else "Налаштувати підключення", {
                                        if (ready) confirm = true else page = if (!setup.paired || !setup.hasKey) Page.CONNECT else Page.PHONE
                                    }, enabled = !setup.testing)
                                    if (ready && !receiver.running) Hint("Один дзвінок · очікування до 20 хв")
                                }
                                Panel {
                                    StatusLine("ChatGPT", setup.paired, if (setup.paired) "Підключено" else "Не підключено") { page = Page.CONNECT }
                                    HorizontalDivider()
                                    StatusLine("OpenAI API", setup.hasKey, if (setup.hasKey) "Налаштовано" else "Потрібен ключ") { page = Page.CONNECT }
                                    HorizontalDivider()
                                    StatusLine("Телефон", shell.running, if (shell.running) "Готовий" else "Потрібен доступ") { page = Page.PHONE }
                                }
                                receiver.lastResult?.let {
                                    Panel {
                                        Text("Останній результат", style = MaterialTheme.typography.titleSmall)
                                        Text(it.summary)
                                        TextButton(onClick = { vm.refresh(); page = Page.HISTORY }) { Text("Відкрити історію") }
                                    }
                                }
                            }
                            Page.SETTINGS -> {
                                Panel {
                                    MenuRow("Підключення", "ChatGPT та API-ключ") { page = Page.CONNECT }
                                    HorizontalDivider()
                                    MenuRow("Доступ до телефону", if (shell.running) "Активний" else "Налаштувати Android") { page = Page.PHONE }
                                    HorizontalDivider()
                                    MenuRow("Асистент", "${setup.profile.name} · ${VoiceModel.fromApiName(setup.model).label}") { page = Page.ASSISTANT }
                                }
                                Panel {
                                    MenuRow("Діагностика", "Автоматична перевірка та звіт") { page = Page.DIAGNOSTICS }
                                    HorizontalDivider()
                                    MenuRow("Історія дзвінків", "Локальні результати") { vm.refresh(); page = Page.HISTORY }
                                    HorizontalDivider()
                                    MenuRow("Робота у фоні", "Налаштування батареї Android") { activity.batterySettings() }
                                }
                                Hint("Phone Agent ${activity.packageManager.getPackageInfo(activity.packageName, 0).versionName}")
                            }
                            Page.CONNECT -> ConnectionScreen(setup, blocked, vm, activity)
                            Page.PHONE -> PhoneScreen(shell, blocked, activity)
                            Page.ASSISTANT -> AssistantScreen(setup, blocked, vm)
                            Page.DIAGNOSTICS -> DiagnosticsScreen(setup, receiver, shell, vm, activity)
                            Page.HISTORY -> HistoryScreen(setup, blocked, vm)
                        }
                        if (setup.message.isNotBlank()) {
                            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(14.dp)) {
                                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(setup.message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    TextButton(onClick = { vm.message("") }) { Text("OK") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Підключити приймач?") },
        text = { Text("ChatGPT зможе здійснити один дзвінок протягом наступних 20 хв. Голосовий API тарифікується окремо. Максимальна тривалість: ${setup.profile.maxSeconds} с.") },
        confirmButton = { TextButton(onClick = { confirm = false; activity.startReceiver() }) { Text("Підключити") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Скасувати") } })
}

@Composable private fun Panel(active: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}
@Composable private fun Primary(label: String, action: () -> Unit, enabled: Boolean = true, error: Boolean = false) {
    Button(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(14.dp), colors = if (error) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors()) { Text(label, fontWeight = FontWeight.SemiBold) }
}
@Composable private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable private fun MenuRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.titleMedium); Hint(subtitle) }
        Text("›", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
    }
}
@Composable private fun StatusLine(title: String, ready: Boolean, status: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Surface(shape = RoundedCornerShape(50), color = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
            Text(status, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable private fun ConnectionScreen(setup: SetupState, blocked: Boolean, vm: AgentViewModel, activity: BridgeActivity) {
    var code by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var forget by remember { mutableStateOf("") }
    Panel {
        Text("ChatGPT", style = MaterialTheme.typography.titleLarge)
        Hint(if (setup.paired) "Пристрій сполучено." else "Відкрий сторінку сполучення й повернися із зашифрованим кодом.")
        Primary(if (setup.paired) "Сполучити повторно" else "Сполучити з ChatGPT", { vm.beginPairing(activity::openPairing) }, !blocked)
        OutlinedTextField(code, { code = it }, label = { Text("Код сполучення") }, modifier = Modifier.fillMaxWidth(),
            enabled = !blocked, visualTransformation = PasswordVisualTransformation(), maxLines = 2)
        OutlinedButton(onClick = { vm.acceptPairing(code); code = "" }, enabled = !blocked && code.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Підтвердити код") }
        if (setup.paired) TextButton(onClick = { forget = "bridge" }, enabled = !blocked) { Text("Від’єднати") }
    }
    Panel {
        Text("OpenAI API", style = MaterialTheme.typography.titleLarge)
        Hint(if (setup.hasKey) "Ключ збережено на цьому пристрої." else "Введи власний API-ключ. Голосова модель оплачується окремо від підписки ChatGPT.")
        OutlinedTextField(key, { key = it }, label = { Text("API-ключ") }, modifier = Modifier.fillMaxWidth(),
            enabled = !blocked, singleLine = true, visualTransformation = PasswordVisualTransformation())
        Primary("Зберегти ключ", { vm.saveKey(key); key = "" }, !blocked && key.isNotBlank())
        if (setup.hasKey) TextButton(onClick = { forget = "key" }, enabled = !blocked) { Text("Видалити ключ") }
    }
    if (forget.isNotEmpty()) AlertDialog(onDismissRequest = { forget = "" }, title = { Text("Видалити підключення?") },
        text = { Text("Доступ знадобиться налаштувати повторно.") },
        confirmButton = { TextButton(onClick = { if (forget == "key") vm.forgetKey() else vm.forgetBridge(); forget = "" }) { Text("Видалити") } },
        dismissButton = { TextButton(onClick = { forget = "" }) { Text("Скасувати") } })
}

@Composable private fun PhoneScreen(shell: ShellRuntime.State, blocked: Boolean, activity: BridgeActivity) {
    var manual by rememberSaveable { mutableStateOf(false) }
    var port by rememberSaveable { mutableStateOf("") }
    var pairPort by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    val enabled = !blocked && !shell.busy
    Panel(active = shell.running) {
        Text(if (shell.running) "Телефон готовий" else if (shell.paired) "Доступ налаштовано" else "Налаштуй доступ Android",
            style = MaterialTheme.typography.titleLarge)
        Text(shell.message)
        if (shell.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!shell.running) {
            Hint("Увімкни параметри розробника → Wireless debugging. Підключися до Wi-Fi.")
            if (!shell.paired) {
                Primary("Сполучити пристрій", { activity.pairNotification() }, enabled)
                Hint("У Wireless debugging відкрий сполучення за кодом. У сповіщенні Phone Agent введи порт і шестизначний код.")
            } else Primary("Запустити доступ", { ShellRuntime.startAuto(activity) }, enabled)
            TextButton(onClick = activity::developerSettings, enabled = enabled) { Text("Параметри розробника") }
            TextButton(onClick = { manual = !manual }, enabled = enabled) { Text(if (manual) "Приховати ручне налаштування" else "Ручне налаштування") }
        } else {
            Hint("Після перезавантаження Android запусти доступ повторно.")
            if (blocked) Hint("Зупини приймач перед завершенням доступу.")
            else OutlinedButton(onClick = { ShellRuntime.stop { IAgentCall.Stub.asInterface(it).destroy() } },
                enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Зупинити доступ") }
        }
    }
    if (manual && !shell.running) Panel {
        Text("Ручний запуск", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("Порт підключення ADB") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), enabled = enabled)
        Primary("Запустити", { ShellRuntime.start(activity, port.toIntOrNull() ?: 0) }, enabled && shell.paired)
        HorizontalDivider()
        OutlinedTextField(pairPort, { pairPort = it.filter(Char::isDigit) }, label = { Text("Порт сполучення") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), enabled = enabled)
        OutlinedTextField(pairCode, { pairCode = it.filter(Char::isDigit).take(6) }, label = { Text("Код сполучення") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), enabled = enabled)
        OutlinedButton(onClick = { ShellRuntime.pair(activity, pairPort.toIntOrNull() ?: 0, pairCode); pairCode = "" },
            enabled = enabled && pairCode.length == 6, modifier = Modifier.fillMaxWidth()) { Text("Сполучити вручну") }
    }
}

@Composable private fun AssistantScreen(setup: SetupState, blocked: Boolean, vm: AgentViewModel) {
    var draft by remember(setup.profile) { mutableStateOf(setup.profile) }
    var model by remember(setup.model) { mutableStateOf(setup.model) }
    var duration by remember(setup.profile) { mutableStateOf(setup.profile.maxSeconds.toString()) }
    val seconds = duration.toIntOrNull()
    val valid = seconds != null && seconds >= CallPolicy.MIN_SECONDS
    Panel {
        Text("Модель", style = MaterialTheme.typography.titleMedium)
        VoiceModel.entries.forEach { option ->
            Row(Modifier.fillMaxWidth().clickable(enabled = !blocked) { model = option.apiName }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(model == option.apiName, onClick = { model = option.apiName }, enabled = !blocked)
                Column { Text(option.label); Hint(option.description) }
            }
        }
        OutlinedTextField(duration, { duration = it.filter(Char::isDigit) }, label = { Text("Максимальна тривалість, с") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), enabled = !blocked,
            singleLine = true, isError = !valid, supportingText = { Text(if (valid) "Будь-яка додатна кількість секунд" else "Введи додатне ціле число") })
    }
    Panel {
        Text("Особистість", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(draft.name, { draft = draft.copy(name = it) }, label = { Text("Ім’я") }, modifier = Modifier.fillMaxWidth(), enabled = !blocked, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("marin", "cedar").forEach { voice ->
                FilterChip(draft.voice == voice, { draft = draft.copy(voice = voice) }, label = { Text(voice) }, enabled = !blocked)
            }
        }
        OutlinedTextField(draft.opening, { draft = draft.copy(opening = it) }, label = { Text("Вступне слово") },
            supportingText = { Text("Твій текст. {name} підставляє ім’я.") }, modifier = Modifier.fillMaxWidth(), enabled = !blocked, minLines = 3)
        OutlinedTextField(draft.style, { draft = draft.copy(style = it) }, label = { Text("Стиль розмови") },
            modifier = Modifier.fillMaxWidth(), enabled = !blocked, minLines = 3)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Запитувати дозвіл на розмову", Modifier.weight(1f))
            Switch(draft.askConsent, { draft = draft.copy(askConsent = it) }, enabled = !blocked)
        }
        if (draft.askConsent) OutlinedTextField(draft.consentPrompt, { draft = draft.copy(consentPrompt = it) },
            label = { Text("Запитання") }, modifier = Modifier.fillMaxWidth(), enabled = !blocked)
        Primary("Зберегти", { vm.saveProfile(draft.copy(maxSeconds = seconds!!), model) }, !blocked && valid)
        if (blocked) Hint("Зупини приймач, щоб змінити налаштування.")
    }
}

@Composable private fun DiagnosticsScreen(setup: SetupState, receiver: ReceiverState, shell: ShellRuntime.State,
                                          vm: AgentViewModel, activity: BridgeActivity) {
    var number by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val blocked = receiver.running || setup.testing
    Panel {
        Text("Самоперевірка", style = MaterialTheme.typography.titleLarge)
        Hint("Перевірка Android, телефонного процесу, аудіомаршрутів, PCM, DTMF, Bridge та доступу до OpenAI. Без дзвінків і платної генерації.")
        Primary(if (setup.testing) "Перевіряю…" else "Запустити всі тести", vm::runDiagnostics, !blocked && !shell.busy)
        if (setup.testing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (receiver.running) Hint("Спочатку зупини приймач.")
        val checks = if (setup.testing) setup.checks else setup.report?.checks.orEmpty()
        if (checks.isNotEmpty()) {
            if (!setup.testing) Text("${setup.report?.passed ?: 0} успішно · ${setup.report?.failed ?: 0} помилок",
                style = MaterialTheme.typography.titleMedium)
            checks.forEach { check ->
                HorizontalDivider()
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when (check.status) { CheckStatus.PASS -> "✓"; CheckStatus.FAIL -> "×"; CheckStatus.SKIP -> "–" },
                        color = if (check.status == CheckStatus.FAIL) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleLarge)
                    Column { Text(check.name, fontWeight = FontWeight.Medium); SelectionContainer { Hint(check.detail) } }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.export(activity::shareReport) }, enabled = !setup.testing, modifier = Modifier.weight(1f)) { Text("Поділитися") }
            OutlinedButton(onClick = { vm.export(activity::copyReport) }, enabled = !setup.testing, modifier = Modifier.weight(1f)) { Text("Копіювати") }
        }
    }
    Panel {
        Text("Тестовий дзвінок", style = MaterialTheme.typography.titleLarge)
        Hint("Перевірка реального аудіо. Використовує SIM і платний голосовий API; лише номер людини, яка погодилася на тест.")
        OutlinedTextField(number, { number = it.filter { ch -> ch.isDigit() || ch == '+' } }, label = { Text("Номер +380…") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !blocked)
        Primary("Тестовий дзвінок", { confirm = true }, !blocked && shell.running && setup.hasKey && CallPolicy.allowed(number))
        if (receiver.running) OutlinedButton(onClick = activity::stopReceiver, modifier = Modifier.fillMaxWidth()) { Text("Зупинити") }
        receiver.lastResult?.let { Text(it.summary, style = MaterialTheme.typography.bodyMedium) }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Підтвердити тестовий дзвінок?") },
        text = { Text("Зателефонувати на $number? Підтверди, що співрозмовник погодився на тест.") },
        confirmButton = { TextButton(onClick = { confirm = false; activity.startReceiver(number) }) { Text("Подзвонити") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Скасувати") } })
}

@Composable private fun HistoryScreen(setup: SetupState, blocked: Boolean, vm: AgentViewModel) {
    var confirm by remember { mutableStateOf(false) }
    if (setup.history.isEmpty()) Panel { Text("Дзвінків ще немає"); Hint("Тут з’являтимуться результати завершених дзвінків.") }
    setup.history.forEach { entry ->
        Panel {
            Text(DateFormat.getDateTimeInstance().format(Date(entry.timeMillis)), style = MaterialTheme.typography.labelLarge)
            Text("${entry.status} · ${entry.durationSeconds} с${if (entry.localTest) " · тест" else ""}", style = MaterialTheme.typography.titleMedium)
            Text(entry.summary)
            Hint(VoiceModel.fromApiName(entry.model).label)
        }
    }
    if (setup.history.isNotEmpty()) TextButton(onClick = { confirm = true }, enabled = !blocked) { Text("Очистити історію") }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Очистити історію?") },
        text = { Text("Локальні результати буде видалено.") },
        confirmButton = { TextButton(onClick = { confirm = false; vm.clearHistory() }) { Text("Очистити") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Скасувати") } })
}
