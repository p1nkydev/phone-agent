package dev.phoneagent.lab

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.phoneagent.diagnostics.*
import dev.phoneagent.domain.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class SetupState(val paired: Boolean = false, val hasKey: Boolean = false,
                      val profile: AssistantProfile = AssistantProfile(), val model: String = VoiceModel.QUALITY.apiName,
                      val history: List<CallHistoryEntry> = emptyList(), val report: DiagnosticReport? = null,
                      val checks: List<Check> = emptyList(), val testing: Boolean = false, val message: String = "")

class AgentViewModel(private val settings: SettingsRepository, private val history: HistoryRepository,
                     private val diagnostics: DiagnosticsRunner, private val journal: EventJournal): ViewModel() {
    private val mutable = MutableStateFlow(SetupState())
    val state = mutable.asStateFlow()
    init { refresh() }
    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        try {
            val paired = runCatching { settings.credentials() != null }.getOrDefault(false)
            val hasKey = runCatching { settings.apiKey() != null }.getOrDefault(false)
            val entries = runCatching { history.entries() }.getOrDefault(emptyList())
            mutable.update { it.copy(paired = paired, hasKey = hasKey, profile = settings.profile(),
                model = settings.model(), history = entries, report = diagnostics.latest()) }
        } catch (e: Exception) { fail("refresh", e) }
    }
    fun message(text: String) = mutable.update { it.copy(message = text) }
    fun saveProfile(profile: AssistantProfile, model: String) = change("Налаштування збережено.") {
        settings.saveProfile(profile); settings.saveModel(model)
    }
    fun saveKey(key: String) = change("Ключ збережено.") { settings.saveApiKey(key) }
    fun forgetKey() = change("Ключ видалено.") { settings.forgetApiKey() }
    fun forgetBridge() = change("Пристрій від’єднано.") { settings.forget() }
    fun acceptPairing(code: String) = change("ChatGPT підключено.") { settings.acceptPairing(code) }
    fun beginPairing(open: (String) -> Unit) = viewModelScope.launch {
        try { open(withContext(Dispatchers.IO) { settings.beginPairing() }) }
        catch (e: Exception) { fail("pairing", e) }
    }
    fun clearHistory() = change("Історію очищено.") { history.clear() }
    private fun change(success: String, action: () -> Unit) {
        if (BridgeRuntime.state.value.running || mutable.value.testing) return
        viewModelScope.launch(Dispatchers.IO) {
            try { action(); message(success); refresh() }
            catch (e: Exception) { fail("settings", e) }
        }
    }
    private fun fail(code: String, e: Exception) {
        journal.failure("ui", code, e)
        message("Не вдалося виконати дію: ${e.javaClass.simpleName}.")
    }
    fun runDiagnostics() {
        if (mutable.value.testing || BridgeRuntime.state.value.running) return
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
