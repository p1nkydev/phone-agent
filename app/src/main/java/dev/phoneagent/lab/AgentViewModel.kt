package dev.phoneagent.lab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.phoneagent.diagnostics.*
import dev.phoneagent.domain.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class SettingsChange { ASSISTANT, API_KEY, PAIRING, BEGIN_PAIRING, FORGET_KEY, FORGET_BRIDGE, CLEAR_HISTORY }

data class SetupState(val paired: Boolean = false, val hasKey: Boolean = false,
                      val profile: AssistantProfile = AssistantProfile(), val model: String = VoiceModel.QUALITY.apiName,
                      val history: List<CallHistoryEntry> = emptyList(), val report: DiagnosticReport? = null,
                      val checks: List<Check> = emptyList(), val testing: Boolean = false, val message: String = "",
                      val loaded: Boolean = false, val changeInProgress: SettingsChange? = null,
                      val completedChange: SettingsChange? = null, val completedChangeWasReplacement: Boolean = false,
                      val pairingUnavailable: Boolean = false, val apiKeyUnavailable: Boolean = false,
                      val assistantUnavailable: Boolean = false, val historyUnavailable: Boolean = false) {
    val saving: Boolean get() = changeInProgress != null
}

class AgentViewModel(private val settings: SettingsRepository, private val history: HistoryRepository,
                     private val diagnostics: DiagnosticsRunner, private val journal: EventJournal): ViewModel() {
    private val mutable = MutableStateFlow(SetupState())
    val state = mutable.asStateFlow()
    private val settingsLock = Mutex()
    init { refresh() }

    private fun readSetup(): SetupState {
        val previous = mutable.value
        val paired = runCatching { settings.credentials() != null }
            .onFailure { journal.failure("ui", "read_pairing", it) }
        val hasKey = runCatching { settings.apiKey() != null }
            .onFailure { journal.failure("ui", "read_key", it) }
        val assistant = runCatching { settings.profile() to settings.model() }
            .onFailure { journal.failure("ui", "read_assistant", it) }
        val entries = runCatching { history.entries() }
            .onFailure { journal.failure("ui", "read_history", it) }
        val (profile, model) = assistant.getOrDefault(previous.profile to previous.model)
        val unavailable = listOfNotNull("ChatGPT".takeIf { paired.isFailure },
            "API-ключ".takeIf { hasKey.isFailure }, "асистент".takeIf { assistant.isFailure },
            "історія".takeIf { entries.isFailure })
        return SetupState(paired = paired.getOrDefault(false), hasKey = hasKey.getOrDefault(false),
            profile = profile, model = model, history = entries.getOrDefault(previous.history),
            report = diagnostics.latest(), loaded = true, pairingUnavailable = paired.isFailure,
            apiKeyUnavailable = hasKey.isFailure, assistantUnavailable = assistant.isFailure,
            historyUnavailable = entries.isFailure,
            message = if (unavailable.isEmpty()) "" else
                "Не вдалося прочитати: ${unavailable.joinToString()}. Віднови відповідні налаштування.")
    }

    private fun SetupState.withSetup(fresh: SetupState) = copy(
        paired = fresh.paired, hasKey = fresh.hasKey, profile = fresh.profile, model = fresh.model,
        history = fresh.history, report = fresh.report, loaded = fresh.loaded,
        pairingUnavailable = fresh.pairingUnavailable, apiKeyUnavailable = fresh.apiKeyUnavailable,
        assistantUnavailable = fresh.assistantUnavailable, historyUnavailable = fresh.historyUnavailable,
        message = fresh.message.ifBlank { message }
    )

    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        settingsLock.withLock {
            try {
                val fresh = readSetup()
                mutable.update { it.withSetup(fresh) }
            } catch (e: Exception) {
                runCatching { journal.failure("ui", "refresh", e) }
                mutable.update { it.copy(loaded = true, paired = false, hasKey = false,
                    pairingUnavailable = true, apiKeyUnavailable = true, assistantUnavailable = true,
                    historyUnavailable = true,
                    message = "Не вдалося завантажити налаштування. Віднови підключення або перезапусти застосунок.") }
            }
        }
    }
    fun message(text: String) = mutable.update { it.copy(message = text) }
    suspend fun previewVoice(profile: AssistantProfile, model: String) =
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
            check(!BridgeRuntime.state.value.running)
            val key = requireNotNull(settings.apiKey())
            dev.phoneagent.voice.VoicePreview.play(key, profile, VoiceModel.fromApiName(model))
        }

    fun saveProfile(profile: AssistantProfile, model: String) = change(SettingsChange.ASSISTANT, "Налаштування збережено.") {
        settings.saveAssistant(profile, model)
    }
    fun saveKey(key: String) = change(SettingsChange.API_KEY, "Ключ збережено.") { settings.saveApiKey(key) }
    fun forgetKey() = change(SettingsChange.FORGET_KEY, "Ключ видалено.") { settings.forgetApiKey() }
    fun forgetBridge() = change(SettingsChange.FORGET_BRIDGE, "Пристрій від’єднано.") { settings.forget() }
    fun acceptPairing(code: String) = change(SettingsChange.PAIRING, "ChatGPT підключено.") { settings.acceptPairing(code) }

    fun beginPairing(open: (String) -> Unit) {
        if (beginChange(SettingsChange.BEGIN_PAIRING) == null) return
        viewModelScope.launch {
            try {
                val url = withContext(Dispatchers.IO) { settingsLock.withLock { settings.beginPairing() } }
                open(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { fail("pairing", e) }
            finally { finishChange(SettingsChange.BEGIN_PAIRING) }
        }
    }

    fun clearHistory() = change(SettingsChange.CLEAR_HISTORY, "Історію очищено.") { history.clear() }

    private fun beginChange(type: SettingsChange): SetupState? {
        while (true) {
            val current = mutable.value
            if (BridgeRuntime.state.value.running || current.testing || current.saving ||
                !current.loaded || current.completedChange != null) return null
            if (mutable.compareAndSet(current, current.copy(changeInProgress = type, message = ""))) return current
        }
    }

    private fun finishChange(type: SettingsChange) = mutable.update {
        if (it.changeInProgress == type) it.copy(changeInProgress = null) else it
    }

    /** A completion belongs to exactly one successful mutation and survives rotation. */
    fun consumeChange(expected: SettingsChange) = mutable.update {
        if (it.completedChange == expected)
            it.copy(completedChange = null, completedChangeWasReplacement = false)
        else it
    }

    private fun change(type: SettingsChange, success: String, action: () -> Unit) {
        val before = beginChange(type) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            var published = false
            try {
                settingsLock.withLock {
                    check(!BridgeRuntime.state.value.running) { "Receiver is running" }
                    action()
                    val fresh = readSetup()
                    val verified = when (type) {
                        SettingsChange.API_KEY -> fresh.hasKey && !fresh.apiKeyUnavailable
                        SettingsChange.PAIRING -> fresh.paired && !fresh.pairingUnavailable
                        SettingsChange.FORGET_KEY -> !fresh.hasKey && !fresh.apiKeyUnavailable
                        SettingsChange.FORGET_BRIDGE -> !fresh.paired && !fresh.pairingUnavailable
                        SettingsChange.ASSISTANT -> !fresh.assistantUnavailable
                        SettingsChange.CLEAR_HISTORY -> fresh.history.isEmpty() && !fresh.historyUnavailable
                        SettingsChange.BEGIN_PAIRING -> false
                    }
                    val replacing = when (type) {
                        SettingsChange.PAIRING -> before.paired
                        SettingsChange.API_KEY -> before.hasKey
                        else -> false
                    }
                    mutable.update {
                        it.withSetup(fresh).copy(
                            message = if (verified) listOf(success, fresh.message).filter(String::isNotBlank).joinToString(" ")
                            else fresh.message.ifBlank { "Не вдалося підтвердити зміну налаштувань. Спробуй ще раз." },
                            changeInProgress = null, completedChange = type.takeIf { verified },
                            completedChangeWasReplacement = verified && replacing
                        )
                    }
                    published = true
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fail("settings", e) }
            finally { if (!published) finishChange(type) }
        }
    }
    private fun fail(code: String, e: Exception) {
        runCatching { journal.failure("ui", code, e) }
        message("Не вдалося виконати дію: ${e.javaClass.simpleName}.")
    }
    fun runDiagnostics() {
        if (mutable.value.testing || mutable.value.saving || !mutable.value.loaded || BridgeRuntime.state.value.running) return
        mutable.update { it.copy(testing = true, checks = emptyList(), message = "") }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val report = diagnostics.run({ BridgeRuntime.state.value.running }) { checks ->
                    mutable.update { it.copy(checks = checks) }
                }
                mutable.update { it.copy(report = report) }
            } catch (e: Exception) { fail("diagnostics", e) }
            finally { mutable.update { it.copy(testing = false) } }
        }
    }
    fun export(open: (File) -> Unit) = viewModelScope.launch {
        try { open(withContext(Dispatchers.IO) { diagnostics.export(mutable.value.report) }) }
        catch (e: Exception) { fail("export", e) }
    }
}
