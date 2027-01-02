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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.content.FileProvider
import dev.phoneagent.shellruntime.ShellRuntime
import dev.phoneagent.shellruntime.PairReplyReceiver
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.File

internal val AgentLight = lightColorScheme(
    primary = Color(0xFF086B58), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F1E9), onPrimaryContainer = Color(0xFF084C40),
    background = Color(0xFFF5F7F6), onBackground = Color(0xFF18221F),
    surface = Color.White, onSurface = Color(0xFF17221F),
    surfaceVariant = Color(0xFFE8EFEB), onSurfaceVariant = Color(0xFF465650),
    outline = Color(0xFF84978F), outlineVariant = Color(0xFFD6E0DB),
    error = Color(0xFFA73436)
)
internal val AgentDark = darkColorScheme(
    primary = Color(0xFF88D8BE), onPrimary = Color(0xFF06382C),
    primaryContainer = Color(0xFF174D40), onPrimaryContainer = Color(0xFFCBF5E7),
    background = Color(0xFF101815), onBackground = Color(0xFFE3EEE9),
    surface = Color(0xFF1A2521), onSurface = Color(0xFFE3EEE9),
    surfaceVariant = Color(0xFF273831), onSurfaceVariant = Color(0xFFB6CAC1),
    outline = Color(0xFF84998D), outlineVariant = Color(0xFF364B41),
    error = Color(0xFFFFB4AC)
)

class BridgeActivity : ComponentActivity() {
    internal val openRobot=kotlinx.coroutines.flow.MutableStateFlow(false)
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        if(intent.getBooleanExtra("open_robot",false)) openRobot.value=true
    }
    private val vm: AgentViewModel by viewModel()
    private var notificationAction: (() -> Unit)? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = notificationAction
        notificationAction = null
        if (granted) action?.invoke() else android.widget.Toast.makeText(this,"Запуск скасовано. Дозволь сповіщення Personal Agent у налаштуваннях Android.",android.widget.Toast.LENGTH_LONG).show()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if(savedInstanceState==null) openRobot.value=intent.getBooleanExtra("open_robot",false)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) AgentDark else AgentLight) {
                AgentScreens(vm, this)
            }
        }
    }
    override fun onResume() {
        super.onResume()
        ShellRuntime.initialize(this)
        vm.refresh()
    }
    internal fun notifications(action: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) action()
        else { notificationAction = action; notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
    fun toggleHome(enable: Boolean, lights: Boolean=false) {
        val intent = Intent(this, HomeReceiver::class.java)
        val selected = if(lights) HomeReceiver.lightEnabled else HomeReceiver.rockEnabled
        if (enable) notifications {
            startForegroundService(intent.putExtra("module",if(lights) "lights" else "vacuum"))
        } else {
            selected.value=false
            if(!HomeReceiver.lightEnabled.value && !HomeReceiver.rockEnabled.value) stopService(intent)
        }
    }
    fun startReceiver(number: String? = null) = notifications {
        if (BridgeRuntime.state.value.running || vm.state.value.testing ||
            !vm.state.value.loaded || vm.state.value.saving) return@notifications
        try {
            val intent = Intent(this, BridgeService::class.java)
            if (number != null) intent.setAction(BridgeService.ACTION_LOCAL_TEST).putExtra(BridgeService.TEST_NUMBER, number)
            startForegroundService(intent)
        } catch (e: Exception) { vm.message("Не вдалося запустити приймач: ${e.javaClass.simpleName}") }
    }
    fun stopReceiver() { startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACTION_STOP)) }
    fun openPairing(url: String) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    fun developerSettings() {
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            .onFailure { vm.message("Відкрий параметри розробника вручну.") }
    }
    fun batterySettings() { runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
    fun pairNotification() = notifications {
        runCatching { PairReplyReceiver.show(this); developerSettings() }
            .onFailure { vm.message("Не вдалося показати сповіщення сполучення.") }
    }
    fun shareReport(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.reports", file)
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newUri(contentResolver, "Diagnostics", uri) }
        startActivity(Intent.createChooser(intent, "Поділитися діагностикою"))
    }
    fun copyReport(file: File) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Phone Agent diagnostics", file.readText()))
        vm.message("Звіт скопійовано.")
    }
}
