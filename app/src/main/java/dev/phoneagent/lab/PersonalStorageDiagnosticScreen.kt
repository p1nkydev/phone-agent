package dev.phoneagent.lab

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.phoneagent.data.personal.AndroidPersonalStores
import dev.phoneagent.data.personal.DiagnosticFixtureCodec
import dev.phoneagent.data.personal.DiagnosticFixtureValue
import dev.phoneagent.data.personal.diagnosticFixtureContext
import dev.phoneagent.domain.personal.*
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private tailrec fun Context.findBridgeActivity(): BridgeActivity? = when (this) {
    is BridgeActivity -> this
    is ContextWrapper -> if (baseContext === this) null else baseContext.findBridgeActivity()
    else -> null
}

private fun fixture(counter: Int) = RecordDraft(
    DiagnosticFixtureValue(counter), RecordTime(Instant.EPOCH, ZoneId.of("UTC")),
    RecordSource(RecordSourceKind.OWNER), RecordPrecision.EXACT,
)

/** Explicitly opened by a local owner from diagnostics; never creates or edits real data. */
@Composable
internal fun PersonalStorageDiagnosticScreen(onBack: () -> Unit, embedded: Boolean = false) {
    val activity = LocalContext.current.findBridgeActivity()
    val context = LocalContext.current.applicationContext
    val receiverActive by RecordBridgeReceiver.active.collectAsState()
    val receiverStatus by RecordBridgeReceiver.status.collectAsState()
    var records by remember { mutableStateOf<List<StoredRecord<DiagnosticFixtureValue>>>(emptyList()) }
    var selectedId by remember { mutableStateOf<RecordId?>(null) }
    var busy by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var confirmErase by remember { mutableStateOf(false) }
    var eraseAllowed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun run(action: (RecordRepository<DiagnosticFixtureValue>) -> MutationResult?) {
        busy = true
        try {
            val (result, rows) = withContext(Dispatchers.IO) {
                val repo = AndroidPersonalStores.open(context, diagnosticFixtureContext, DiagnosticFixtureCodec)
                action(repo) to repo.page(limit = 20).records
            }
            records = rows
            if (rows.none { it.id == selectedId }) selectedId = rows.firstOrNull()?.id
            status = when (result) {
                is MutationResult.Committed -> "Збережено локально"
                null -> "Перевірено локальне сховище"
                else -> "Зміна не застосована. Оновіть запис і спробуйте ще раз."
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "Сховище недоступне. Дані не очищено автоматично."
        } finally {
            busy = false
        }
    }

    LaunchedEffect(Unit) { run { null } }
    LaunchedEffect(receiverActive) {
        while (true) {
            eraseAllowed = withContext(Dispatchers.IO) { RecordBridgeEraseGuard.mayErase(context) }
            delay(5_000)
        }
    }

    Column(
        // The unified app shell supplies scrolling, padding and Back in embedded mode.
        if (embedded) Modifier.fillMaxWidth() else Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!embedded) {
            TextButton(onClick = onBack) { Text("Назад") }
            Text("Перевірка локальних даних", style = MaterialTheme.typography.headlineSmall)
        }
        Text("Тільки штучний тестовий запис. Не використовує налаштування, рахунки або історію пристроїв.")
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotBlank()) Text(status)
        val row = records.firstOrNull { it.id == selectedId }
        Text("Тестовий Bridge · лише штучні записи", style = MaterialTheme.typography.titleMedium)
        Text(receiverStatus)
        Text("За твоїм дозволом приймає тільки тестові команди сполученого ChatGPT до 20 хвилин. Не читає рахунки чи пристрої. Немає автоматичного запуску.")
        if (!receiverActive) {
            Button(onClick = {
                if (activity == null) status = "Не вдалося відкрити приймач."
                else activity.notifications {
                    runCatching { activity.startForegroundService(Intent(activity, RecordBridgeReceiver::class.java)
                        .setAction(RecordBridgeReceiver.START)) }
                        .onFailure { status = "Не вдалося запустити тестовий Bridge." }
                }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Дозволити тестовий Bridge") }
        } else {
            OutlinedButton(onClick = {
                context.stopService(Intent(context, RecordBridgeReceiver::class.java))
            }, modifier = Modifier.fillMaxWidth()) { Text("Зупинити тестовий Bridge") }
        }
        Text("Тестові записи (до 20; натисни ID для вибору)")
        if (records.isEmpty()) Text("Тестового запису немає")
        records.forEach { record ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { selectedId = record.id }) {
                        Text((if (selectedId == record.id) "✓ " else "") + record.id.value)
                    }
                    Text("Тестове число: ${record.draft.value.counter}")
                    Text("Ревізія: ${record.revision}")
                }
            }
        }
        Button(
            onClick = { scope.launch { run { it.create(CommandId.random(), RecordId.random(), fixture(1)) } } },
            enabled = !busy && row == null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Створити тестовий запис") }
        if (row != null) {
            Button(
                onClick = { scope.launch { run {
                    it.update(CommandId.random(), row.id, row.revision, fixture(row.draft.value.counter + 1))
                } } },
                enabled = !busy && row.draft.value.counter < 999,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Збільшити тестове число") }
            OutlinedButton(
                onClick = { scope.launch { run { it.delete(CommandId.random(), row.id, row.revision) } } },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Видалити тестовий запис") }
        }
        OutlinedButton(
            onClick = { scope.launch { run { null } } },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Прочитати зі сховища") }
        Text("Після створення або оновлення закрийте застосунок і відкрийте цю діагностику знову. Число та ревізія мають зберегтися.")
        TextButton(onClick = { confirmErase = true }, enabled = !busy && !receiverActive && eraseAllowed) { Text("Очистити лише тестове сховище") }
        if (!eraseAllowed) Text("Повне очищення недоступне під час Bridge і до 6 хв після останньої перевірки. Окремий запис можна видалити.")
    }
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text("Очистити тестові дані?") },
            text = { Text("Очищається лише цей ізольований тест, включно з квитанціями повторів. Спочатку зупини Bridge та дочекайся результатів усіх команд або завершення їхнього терміну.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmErase = false
                    scope.launch {
                        run { repository ->
                            if (RecordBridgeEraseGuard.eraseIfSafe(context) { repository.erase() }) null
                            else MutationResult.InvalidPayload
                        }
                    }
                }) { Text("Очистити тест") }
            },
            dismissButton = { TextButton(onClick = { confirmErase = false }) { Text("Скасувати") } },
        )
    }
}
