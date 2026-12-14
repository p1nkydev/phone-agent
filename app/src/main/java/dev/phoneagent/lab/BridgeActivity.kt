package dev.phoneagent.lab

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class BridgeActivity : ComponentActivity() {
    private lateinit var storage: BridgeStorage
    private var paired by mutableStateOf(false)
    private var code by mutableStateOf("")
    private var message by mutableStateOf("")
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startReceiver() else message = "Notifications are required for a visible background test."
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storage = BridgeStorage(this)
        paired = runCatching { storage.credentials() != null }.getOrDefault(false)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxWidth()) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("ChatGPT Bridge", style = MaterialTheme.typography.headlineMedium)
                        Text("Test only: no calls, microphone, AI or charges.")
                        Text(if (paired) "Device paired" else "Device not paired", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = ::openPairing, enabled = !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Pair with ChatGPT") }
                        OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Encrypted pairing code from Site") }, modifier = Modifier.fillMaxWidth(), enabled = !BridgeRuntime.running.value, maxLines = 3)
                        Button(onClick = ::acceptPairing, enabled = code.isNotBlank() && !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Complete pairing") }
                        Button(onClick = ::requestStart, enabled = paired && !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Start background test (20 min)") }
                        OutlinedButton(onClick = { stopService(Intent(this@BridgeActivity, BridgeService::class.java)) }, enabled = BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Stop receiver") }
                        Text(BridgeRuntime.message.value, style = MaterialTheme.typography.bodyLarge)
                        if (message.isNotBlank()) Text(message)
                        OutlinedButton(onClick = { runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }, modifier = Modifier.fillMaxWidth()) { Text("Battery optimization settings (if needed)") }
                        OutlinedButton(onClick = { storage.forget(); paired = false; code = ""; message = "Local pairing cleared. Re-pair on the Site to revoke old credentials." }, enabled = !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Forget local pairing") }
                        Text("Once online, lock your phone and ask ChatGPT to send a diagnostic ping. The persistent notification lets you stop the test immediately.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    private fun openPairing() {
        try {
            val uri = Uri.parse(storage.beginPairing())
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            message = "Confirm pairing on the private Site, copy the encrypted code, and return here."
        } catch (_: Exception) { message = "Could not open the pairing page." }
    }
    private fun acceptPairing() {
        try { storage.acceptPairing(code); code = ""; paired = true; message = "Paired. Start the background test." }
        catch (_: Exception) { message = "Invalid pairing code. Retry using a newly generated pairing link." }
    }
    private fun requestStart() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else startReceiver()
    }
    private fun startReceiver() {
        try { startForegroundService(Intent(this, BridgeService::class.java)); message = "Receiver starting…" }
        catch (_: Exception) { message = "Unable to start receiver. Try again while the app is visible." }
    }
}
