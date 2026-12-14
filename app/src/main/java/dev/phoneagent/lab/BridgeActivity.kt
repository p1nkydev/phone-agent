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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.Modifier
import rikka.shizuku.Shizuku
import androidx.compose.ui.unit.dp

class BridgeActivity : ComponentActivity() {
    private lateinit var storage: BridgeStorage
    private var paired by mutableStateOf(false)
    private var code by mutableStateOf("")
    private var message by mutableStateOf("")
    private var key by mutableStateOf("")
    private var hasApiKey by mutableStateOf(false)
    private var armCall by mutableStateOf(false)
    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == 95) runOnUiThread {
            message = if (result == PackageManager.PERMISSION_GRANTED) "Shizuku permission granted." else "Shizuku permission denied."
        }
    }
    private fun shizukuReady() = runCatching {
        Shizuku.pingBinder() && Shizuku.getUid() == 2000 &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
    private fun requestShizuku() {
        message = try {
            when {
                !Shizuku.pingBinder() -> "Start Shizuku in wireless debugging mode first."
                Shizuku.getUid() != 2000 -> "Use Shizuku in ADB shell mode, not root."
                shizukuReady() -> "Shizuku is already ready."
                Shizuku.shouldShowRequestPermissionRationale() -> "Grant access in the Shizuku app."
                else -> { Shizuku.requestPermission(95); "Approve the Shizuku permission." }
            }
        } catch (_: Exception) { "Shizuku unavailable." }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startReceiver() else message = "Notifications are required for a visible background test."
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storage = BridgeStorage(this)
        paired = runCatching { storage.credentials() != null }.getOrDefault(false)
        hasApiKey = runCatching { storage.apiKey() != null }.getOrDefault(false)
        Shizuku.addRequestPermissionResultListener(shizukuPermission)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxWidth()) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("ChatGPT Bridge", style = MaterialTheme.typography.headlineMedium)
                        Text("Diagnostic ping is free. Optional SIM-call mode uses your own OpenAI API account.")
                        Text(if (paired) "Device paired" else "Device not paired", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = ::openPairing, enabled = !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Pair with ChatGPT") }
                        OutlinedTextField(value = code, onValueChange = { code = it }, label = { Text("Encrypted pairing code from Site") }, modifier = Modifier.fillMaxWidth(), enabled = !BridgeRuntime.running.value, maxLines = 3)
                        Button(onClick = ::acceptPairing, enabled = code.isNotBlank() && !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Complete pairing") }
                        Text("Optional AI call", style = MaterialTheme.typography.titleLarge)
                        Text(if (hasApiKey) "OpenAI key stored on this phone (Android Keystore)." else "No OpenAI key stored.")
                        OutlinedTextField(value = key, onValueChange = { key = it }, label = { Text("OpenAI project API key") },
                            visualTransformation = PasswordVisualTransformation(), singleLine = true,
                            enabled = !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            try {
                                storage.saveApiKey(key); key = ""; hasApiKey = true; message = "Key encrypted locally."
                            } catch (_: Exception) { message = "Key not saved. Check its format." }
                        }, enabled = key.isNotBlank() && !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Save key locally") }
                        OutlinedButton(onClick = { storage.forgetApiKey(); hasApiKey = false; armCall = false; key = ""; message = "Local OpenAI key removed." },
                            enabled = hasApiKey && !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Forget OpenAI key") }
                        OutlinedButton(onClick = ::requestShizuku, enabled = !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Grant/check Shizuku access") }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = armCall, onCheckedChange = { armCall = it }, enabled = hasApiKey && !BridgeRuntime.running.value)
                            Text("Arm one explicitly requested Ukrainian SIM call in this 20-minute session.")
                        }
                        Text("Call limit: 120 seconds including dialing. Carrier and OpenAI API may charge. An AI disclosure is played before sending peer audio for AI processing. Test only with a consenting person first. No raw recording is saved or uploaded to the Bridge.",
                            style = MaterialTheme.typography.bodySmall)
                        Button(onClick = ::requestStart, enabled = paired && !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) {
                            Text(if (armCall) "Arm one AI call (20 min)" else "Start background ping test (20 min)")
                        }
                        OutlinedButton(onClick = { stopService(Intent(this@BridgeActivity, BridgeService::class.java)) }, enabled = BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Stop receiver") }
                        Text(BridgeRuntime.message.value, style = MaterialTheme.typography.bodyLarge)
                        if (message.isNotBlank()) Text(message)
                        OutlinedButton(onClick = { runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }, modifier = Modifier.fillMaxWidth()) { Text("Battery optimization settings (if needed)") }
                        OutlinedButton(onClick = { storage.forget(); paired = false; code = ""; message = "Local pairing cleared. Re-pair on the Site to revoke old credentials." }, enabled = !BridgeRuntime.running.value, modifier = Modifier.fillMaxWidth()) { Text("Forget local pairing") }
                        Text("After the receiver starts, lock your phone and request a ping or, if armed and ready, one confirmed test call. Stop from the notification or use the normal Phone app to end an unexpected call.", style = MaterialTheme.typography.bodySmall)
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
    override fun onDestroy() {
        key = ""
        Shizuku.removeRequestPermissionResultListener(shizukuPermission)
        super.onDestroy()
    }
    private fun requestStart() {
        if (armCall && (!hasApiKey || !shizukuReady())) {
            message = "Save an OpenAI API key and grant Shizuku access first."
            return
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else startReceiver()
    }
    private fun startReceiver() {
        try {
            val enable = armCall && hasApiKey && shizukuReady()
            startForegroundService(Intent(this, BridgeService::class.java).putExtra(BridgeService.ENABLE_CALLS, enable))
            armCall = false
            message = "Receiver starting…"
        }
        catch (_: Exception) { message = "Unable to start receiver. Try again while the app is visible." }
    }
}
