package dev.phoneagent.lab

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.phoneagent.domain.personal.*
import dev.phoneagent.domain.personal.schedule.*
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val diagnosticScheduleId = RecordId("diagnostic_reminder_fixture")
private val diagnosticZone = ZoneId.of("Europe/Kyiv")

/** Explicit local diagnostic only; no real domain handlers and no automatic test record. */
@Composable
internal fun PersonalScheduleDiagnosticScreen(onBack: () -> Unit, embedded: Boolean = false) {
    val context = LocalContext.current.applicationContext
    var current by remember { mutableStateOf<StoredRecord<ScheduledTask>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var allowed by remember { mutableStateOf(PersonalScheduler.notificationAvailable(context)) }
    var now by remember { mutableStateOf(Instant.now()) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        try {
            current = withContext(Dispatchers.IO) { PersonalScheduler.coordinator(context, diagnostic = true).get(diagnosticScheduleId) }
            allowed = PersonalScheduler.notificationAvailable(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "Локальний планувальник недоступний"
        }
    }

    suspend fun change(action: String) {
        busy = true
        try {
            val (result, queued) = withContext(Dispatchers.IO) {
                val scheduler = PersonalScheduler.coordinator(context, diagnostic = true)
                val previous = scheduler.get(diagnosticScheduleId)
                val time = Instant.now()
                val spec = ScheduleSpec(time.atZone(diagnosticZone).plusMinutes(1).toLocalDateTime(), diagnosticZone)
                val command = CommandId.random()
                val result = if (previous == null && action == "schedule") {
                    scheduler.create(command, diagnosticScheduleId, RecordDraft(
                        ScheduledTask("Тестове нагадування", spec, ScheduleAction(ScheduleActionKind.REMINDER)),
                        RecordTime(time, diagnosticZone), RecordSource(RecordSourceKind.OWNER,
                            ExternalSourceId("diagnostic_reminder_fixture")), RecordPrecision.EXACT,
                    ))
                } else if (previous != null) {
                    val task = previous.draft.value
                    val next = when (action) {
                        "schedule" -> ScheduleTransitions.reschedule(task, spec, time)
                        "cancel" -> ScheduleTransitions.cancel(task, time)
                        "disable" -> ScheduleTransitions.disable(task)
                        "enable" -> ScheduleTransitions.enable(task)
                        "retry" -> ScheduleTransitions.retryBlocked(task, time)
                        "complete" -> {
                            val active = task.current
                            val posted = task.history.lastOrNull {
                                it.generation == task.generation && it.outcome == OccurrenceOutcome.POSTED
                            }
                            if (active != null) ScheduleTransitions.complete(task, task.generation, active.ordinal, time)
                            else posted?.let { ScheduleTransitions.complete(task, it.generation, it.ordinal, time) }
                        }
                        else -> null
                    }
                    if (next == null) MutationResult.InvalidPayload else {
                        val changed = scheduler.change(command, previous, next)
                        if (changed is MutationResult.Committed) {
                            // Clear only this synthetic reminder's previous notifications.
                            task.key(previous.id)?.let { PersonalScheduler.cancelNotification(context, it, diagnostic = true) }
                            task.history.filter { it.generation == task.generation }.forEach {
                                PersonalScheduler.cancelNotification(context, OccurrenceKey(previous.id, it.generation, it.ordinal), diagnostic = true)
                            }
                        }
                        changed
                    }
                } else MutationResult.NotFound
                val latest = scheduler.get(diagnosticScheduleId)
                result to (latest?.let { PersonalScheduler.enqueueFor(context, it, diagnostic = true) } ?: true)
            }
            status = when {
                result !is MutationResult.Committed -> "Зміна не застосована. Оновіть та спробуйте ще раз."
                !queued -> "Збережено, але Android не підтвердив постановку в чергу."
                else -> "Збережено локально."
            }
            refresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "Не вдалося виконати зміну; успіх не підтверджено."
        } finally {
            busy = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        scope.launch {
            allowed = PersonalScheduler.notificationAvailable(context)
            if (allowed) {
                PersonalScheduler.ensureRecovery(context)
                if (current?.draft?.value?.current?.state == OccurrenceState.BLOCKED_PERMISSION) change("retry")
            }
            refresh()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            if (!busy) refresh()
            now = Instant.now()
            delay(3000)
        }
    }

    Column(
        if (embedded) Modifier.fillMaxWidth() else Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!embedded) {
            TextButton(onClick = onBack) { Text("Назад") }
            Text("Перевірка планувальника", style = MaterialTheme.typography.headlineSmall)
        }
        Text("Лише тестове нагадування. Android може відкласти фонову роботу; точний час не гарантовано.")
        Text(if (allowed) "Сповіщення дозволені" else "Сповіщення заборонені в Android")
        if (!allowed) OutlinedButton(onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
            Text("Запросити дозвіл на сповіщення")
        }
        val row = current
        val task = row?.draft?.value
        if (task != null) {
            val timing = when (task.timing(now)) {
                TaskTiming.UPCOMING -> "Очікується"
                TaskTiming.DUE -> "Час нагадування"
                TaskTiming.OVERDUE -> "Прострочено"
                TaskTiming.RUNNING -> "Обробляється"
                TaskTiming.PERMISSION_DENIED -> "Немає дозволу на сповіщення"
                TaskTiming.OFFLINE -> "Немає мережі"
                TaskTiming.DISABLED -> "Вимкнено / недоступна дія"
                TaskTiming.FAILED -> "Помилка"
                TaskTiming.UNCERTAIN -> "Результат не підтверджено"
                TaskTiming.WAITING_COMPLETION -> "Передано Android; очікує виконання"
                TaskTiming.COMPLETED -> "Виконано"
                TaskTiming.CANCELLED -> "Скасовано"
                TaskTiming.EXPIRED -> "Пропущено"
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(timing)
                    Text("Час (Київ): ${task.spec.anchor}")
                    Text("Ревізія: ${row.revision}")
                    task.current?.retryAt?.let { Text("Наступна спроба: ${it.atZone(diagnosticZone).toLocalDateTime()}") }
                }
            }
        } else Text("Тестове нагадування не створено.")
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (status.isNotBlank()) Text(status)
        Button(onClick = { scope.launch { change("schedule") } }, enabled = !busy) {
            Text(if (task == null) "Створити через 1 хвилину" else "Перенести на +1 хвилину")
        }
        if (task?.lifecycle == ScheduleLifecycle.ACTIVE || task?.lifecycle == ScheduleLifecycle.WAITING_COMPLETION ||
            task?.lifecycle == ScheduleLifecycle.DISABLED) {
            OutlinedButton(onClick = { scope.launch { change("cancel") } }, enabled = !busy) { Text("Скасувати") }
            OutlinedButton(onClick = { scope.launch { change("complete") } }, enabled = !busy) { Text("Виконано") }
        }
        if (task?.lifecycle == ScheduleLifecycle.ACTIVE)
            TextButton(onClick = { scope.launch { change("disable") } }, enabled = !busy) { Text("Вимкнути") }
        if (task?.lifecycle == ScheduleLifecycle.DISABLED)
            TextButton(onClick = { scope.launch { change("enable") } }, enabled = !busy) { Text("Увімкнути") }
        if (task?.current?.state?.let { it in setOf(OccurrenceState.BLOCKED_PERMISSION, OccurrenceState.BLOCKED_OFFLINE, OccurrenceState.BLOCKED_DISABLED) } == true)
            TextButton(onClick = { scope.launch { change("retry") } }, enabled = !busy) { Text("Спробувати ще раз") }
        Text("Закрийте застосунок або заблокуйте екран; поверніться сюди й перевірте стан. Дозвіл також можна змінити в налаштуваннях Android.")
    }
}
