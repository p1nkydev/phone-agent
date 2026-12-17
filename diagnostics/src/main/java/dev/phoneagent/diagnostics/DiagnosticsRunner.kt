package dev.phoneagent.diagnostics

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import dev.phoneagent.data.BridgeClient
import dev.phoneagent.data.OpenAiAccessCheck
import dev.phoneagent.domain.*
import dev.phoneagent.shellruntime.ShellRuntime
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.time.Instant

enum class CheckStatus { PASS, FAIL, SKIP }
data class Check(val name: String, val status: CheckStatus, val detail: String)
data class DiagnosticReport(val time: String, val checks: List<Check>) {
    val passed get() = checks.count { it.status == CheckStatus.PASS }
    val failed get() = checks.count { it.status == CheckStatus.FAIL }
}

/** Read-only checks: no dial, audio capture, claim/ack or billable inference. */
class DiagnosticsRunner(private val context: Context, private val settings: SettingsRepository,
                        private val telephony: TelephonyGateway, private val bridge: BridgeClient,
                        private val openAi: OpenAiAccessCheck, private val journal: EventJournal) {
    private val dir = File(context.filesDir, "diagnostics").apply { mkdirs() }
    private val state = AtomicFile(File(context.filesDir, "latest_diagnostic.json"))
    val exportFile = File(dir, "phone-agent-diagnostics.txt")
    fun latest(): DiagnosticReport? = runCatching {
        val json = JSONObject(state.readFully().toString(Charsets.UTF_8))
        val array = json.getJSONArray("checks")
        DiagnosticReport(json.getString("time"), (0 until array.length()).map { i ->
            val row = array.getJSONObject(i)
            Check(row.getString("name"), CheckStatus.valueOf(row.getString("status")), row.getString("detail"))
        })
    }.getOrNull()

    fun run(receiverActive: () -> Boolean, progress: (List<Check>) -> Unit = {}): DiagnosticReport {
        val checks = mutableListOf<Check>()
        fun add(name: String, status: CheckStatus, detail: String) {
            checks += Check(name, status, detail)
            journal.event("diagnostics", status.name.lowercase())
            progress(checks.toList())
        }
        fun probe(name: String, action: () -> Pair<CheckStatus, String>) {
            try { val (status, detail) = action(); add(name, status, detail) }
            catch (e: Exception) { journal.failure("diagnostics", "check_failed", e); add(name, CheckStatus.FAIL, e.javaClass.simpleName) }
        }
        fun test(ok: Boolean, detail: String) = (if (ok) CheckStatus.PASS else CheckStatus.FAIL) to detail
        probe("Android") {
            val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
            test(Build.VERSION.SDK_INT >= 33, "Phone Agent $version; Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}); ${Build.MANUFACTURER} ${Build.MODEL}")
        }
        probe("Локальне сполучення") { test(ShellRuntime.state.value.paired, if (ShellRuntime.state.value.paired) "Підключено" else "Потрібне сполучення Android") }
        val port = runCatching { telephony.connect() }.getOrNull()
        val native = runCatching { port?.diagnostics()?.let(::JSONObject) }.onFailure {
            journal.failure("diagnostics", "shell", it)
        }.getOrNull()
        probe("Телефонний процес") { test(native?.optInt("uid") == 2000, if (native == null) "Не запущений або несумісний; запусти повторно" else "UID ${native.optInt("uid")}") }
        probe("Права та Telecom") {
            if (native == null) CheckStatus.SKIP to "Телефонний процес недоступний"
            else {
                val pre = native.optString("preflight").takeIf { it.matches(Regex("[A-Za-z0-9_:]+")) } ?: "unknown"
                val p = native.optJSONObject("permissions") ?: JSONObject()
                val names = listOf("CALL_AUDIO_INTERCEPTION", "CAPTURE_AUDIO_OUTPUT", "CAPTURE_VOICE_COMMUNICATION_OUTPUT", "MODIFY_AUDIO_ROUTING", "MODIFY_PHONE_STATE", "RECORD_AUDIO", "READ_PHONE_STATE")
                test(pre == "ready", "Preflight: $pre; " + names.joinToString(", ") { "$it=${p.optBoolean(it)}" })
            }
        }
        probe("Телефонне аудіо") {
            if (native == null) CheckStatus.SKIP to "Телефонний процес недоступний"
            else test(native.optBoolean("telephony_input") && native.optBoolean("telephony_output"),
                "Вхід=${native.optBoolean("telephony_input")}; вихід=${native.optBoolean("telephony_output")}; PSTN=${native.opt("pstn_interceptable")}; mode=${native.optInt("audio_mode")}. Маршрут, не фактичний звук.")
        }
        probe("PCM та DTMF") {
            val bytes = Dtmf.pcm("1")
            test(Dtmf.frequencies("1") == (697 to 1209) && bytes.size == 5120 &&
                PcmResample.to8k(PcmResample.to24k(bytes)).contentEquals(bytes), "Локальний тест 8/24 кГц та генерації DTMF")
        }
        probe("ChatGPT Bridge") {
            val cred = settings.credentials()
            when {
                cred == null -> CheckStatus.FAIL to "Не підключено"
                receiverActive() -> CheckStatus.SKIP to "Зупини приймач для окремої перевірки"
                else -> {
                    val locked = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked ?: true
                    bridge.poll(cred, locked, false)
                    test(true, "Сайт відповів; дзвінки не активовано")
                }
            }
        }
        val key = runCatching { settings.apiKey() }.getOrNull()
        probe("OpenAI API · обрана модель") {
            if (key == null) CheckStatus.FAIL to "Ключ не налаштовано"
            else {
                val model = settings.model()
                val status = openAi.check(key, model)
                test(status == 200, "$model: HTTP $status (метадані, без голосової сесії)")
            }
        }
        val report = DiagnosticReport(Instant.now().toString(), checks.toList())
        val json = JSONObject().put("time", report.time).put("checks", JSONArray().apply {
            checks.forEach { put(JSONObject().put("name", it.name).put("status", it.status.name).put("detail", it.detail)) }
        })
        val stream = state.startWrite()
        try { stream.write(json.toString().toByteArray()); state.finishWrite(stream) }
        catch (e: Exception) { state.failWrite(stream); throw e }
        export(report)
        return report
    }

    fun export(report: DiagnosticReport?): File {
        val text = buildString {
            appendLine("Phone Agent • Diagnostic report")
            appendLine(report?.time ?: "Self-test not run")
            report?.checks?.forEach { appendLine("${it.status} | ${it.name} | ${it.detail}") }
            appendLine("No call, raw audio, transcripts, task text, API keys, device tokens or phone numbers are included.")
            appendLine("=== App event journal ===")
            journal.snapshot().forEach { appendLine(it) }
        }
        exportFile.writeText(text)
        return exportFile
    }
}
