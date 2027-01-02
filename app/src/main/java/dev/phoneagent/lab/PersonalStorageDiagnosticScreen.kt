package dev.phoneagent.lab

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.phoneagent.data.personal.AndroidPersonalStores
import dev.phoneagent.data.personal.RecordCodec
import dev.phoneagent.domain.personal.*
import java.nio.ByteBuffer
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val fixtureContext = ContextKey("diagnostic_fixture")
private data class FixtureValue(val counter: Int) {
    init { require(counter in 1..999) }
}
private object FixtureCodec : RecordCodec<FixtureValue> {
    override val version = 1
    override fun encode(value: FixtureValue): ByteArray = ByteBuffer.allocate(4).putInt(value.counter).array()
    override fun decode(version: Int, payload: ByteArray): FixtureValue {
        require(version == 1 && payload.size == 4)
        return FixtureValue(ByteBuffer.wrap(payload).int)
    }
    override fun canonicalIdentity(value: FixtureValue): ByteArray = encode(value)
}

private fun fixture(counter: Int) = RecordDraft(
    FixtureValue(counter), RecordTime(Instant.EPOCH, ZoneId.of("UTC")),
    RecordSource(RecordSourceKind.OWNER), RecordPrecision.EXACT,
)

/** Explicitly opened by a local owner from diagnostics; never creates or edits real data. */
@Composable
internal fun PersonalStorageDiagnosticScreen(onBack: () -> Unit, embedded: Boolean = false) {
    val context = LocalContext.current.applicationContext
    var current by remember { mutableStateOf<StoredRecord<FixtureValue>?>(null) }
    var busy by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var confirmErase by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun run(action: (RecordRepository<FixtureValue>) -> MutationResult?) {
        busy = true
        try {
            val (result, row) = withContext(Dispatchers.IO) {
                val repo = AndroidPersonalStores.open(context, fixtureContext, FixtureCodec)
                action(repo) to repo.page(limit = 1).records.firstOrNull()
            }
            current = row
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

    Column(
        // The unified app shell already supplies scrolling, padding and Back in embedded mode.
        // Composing a second vertical scroll inside it would give the child unbounded height.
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
        val row = current
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (row == null) {
                    Text("Тестового запису немає")
                } else {
                    Text("Тестове число: ${row.draft.value.counter}")
                    Text("Ревізія: ${row.revision}")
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
        TextButton(onClick = { confirmErase = true }, enabled = !busy) { Text("Очистити лише тестове сховище") }
    }
    if (confirmErase) {
        AlertDialog(
            onDismissRequest = { confirmErase = false },
            title = { Text("Очистити тестові дані?") },
            text = { Text("Очищається лише цей ізольований тест, не ваші дані застосунку.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmErase = false
                    scope.launch { run { it.erase(); null } }
                }) { Text("Очистити тест") }
            },
            dismissButton = { TextButton(onClick = { confirmErase = false }) { Text("Скасувати") } },
        )
    }
}
