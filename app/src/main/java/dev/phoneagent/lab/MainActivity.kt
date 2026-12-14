package dev.phoneagent.lab

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val ownerToken = Binder()
    @Volatile private var foreground = false
    private var closed = false
    private var boundRequested = false
    @Volatile private var remote: ICallProbe? = null
    private var args: Shizuku.UserServiceArgs? = null
    private var connected by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var running by mutableStateOf(false)
    private var consent by mutableStateOf(false)
    private var route by mutableStateOf(0)
    private var rate by mutableStateOf(8000)
    private var connectionText by mutableStateOf("Waiting for Shizuku.")
    private var diagnosticText by mutableStateOf("Connect, then refresh diagnostics.")
    private var probeText by mutableStateOf("No test started.")
    private var pollPending = false
    private var epoch = 0

    private val routes = listOf(
        "Call redirection / shell identity",
        "AudioManager platform helpers",
        "Direct telephony route (strict verification)",
    )

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            handler.post {
                if (closed || !boundRequested) return@post
                remote = ICallProbe.Stub.asInterface(service)
                connected = true
                busy = false
                connectionText = "Connected to privileged UserService. Refresh diagnostics."
                refreshDiagnostics()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            handler.post {
                if (closed) return@post
                resetConnection("UserService disconnected. Reconnect and re-check consent.")
            }
        }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener {
        handler.post {
            if (!closed && !connected) connectionText = "Shizuku available. Tap Connect / grant access."
        }
    }
    private val binderDead = Shizuku.OnBinderDeadListener {
        handler.post {
            if (!closed) resetConnection("Shizuku stopped. Restart it and reconnect.")
        }
    }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { code, result ->
        handler.post {
            if (!closed && code == 42) {
                if (result == PackageManager.PERMISSION_GRANTED) connectUserService()
                else connectionText = "Shizuku permission denied. Approve manually to test."
            }
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (closed || !foreground) return
            val client = remote
            if (client != null && !pollPending) {
                pollPending = true
                val generation = epoch
                worker.execute {
                    val result = runCatching { client.isRunning() to client.status() }
                    handler.post {
                        pollPending = false
                        if (!closed && generation == epoch) result
                            .onSuccess { (active, status) -> running = active; probeText = status }
                            .onFailure { resetConnection("Service disconnected: ${it.javaClass.simpleName}") }
                    }
                }
            }
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxWidth()) {
                    val clipboard = LocalClipboardManager.current
                    Column(
                        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                            .verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Phone Agent Lab", style = MaterialTheme.typography.headlineMedium)
                        Text("SIM audio proof-of-concept + ChatGPT bridge test", style = MaterialTheme.typography.bodyLarge)
                        Button(onClick = { startActivity(Intent(this@MainActivity, BridgeActivity::class.java)) }, modifier = Modifier.fillMaxWidth()) {
                            Text("ChatGPT Bridge / pairing test")
                        }
                        Card {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Shizuku", style = MaterialTheme.typography.titleLarge)
                                Text(connectionText)
                                Button(onClick = ::connectOrRequest,
                                    enabled = !connected && !busy, modifier = Modifier.fillMaxWidth()) {
                                    Text("Connect / grant access")
                                }
                                if (connected) OutlinedButton(onClick = ::disconnect,
                                    modifier = Modifier.fillMaxWidth()) { Text("Disconnect") }
                                OutlinedButton(onClick = ::refreshDiagnostics,
                                    enabled = connected && !busy && !running,
                                    modifier = Modifier.fillMaxWidth()) { Text("Refresh diagnostics") }
                            }
                        }
                        Text("1. Prepare a test call", style = MaterialTheme.typography.titleLarge)
                        Text("Use your normal Phone app to call a consenting person on a regular SIM call. Ask them to stay on the line, return to this app and keep the screen on. Do not use emergency or premium numbers. The app does not dial or change call routing globally.")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = consent, onCheckedChange = {
                                consent = it
                                if (!it) stopProbe()
                            }, enabled = connected)
                            Text("I told the other person and have their consent to test call audio and a brief tone.")
                        }
                        Text("2. Choose the audio path", style = MaterialTheme.typography.titleLarge)
                        routes.forEachIndexed { index, name ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = route == index, onClick = { route = index },
                                    enabled = !running && !busy)
                                Text(name)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(8000, 16000).forEach { hz ->
                                FilterChip(selected = rate == hz, onClick = { rate = hz },
                                    enabled = !running && !busy, label = { Text("${hz / 1000} kHz") })
                            }
                        }
                        Text("3. Run one probe at a time", style = MaterialTheme.typography.titleLarge)
                        val canStart = connected && consent && !running && !busy
                        Button(onClick = { runProbe(false) }, enabled = canStart,
                            modifier = Modifier.fillMaxWidth()) { Text("Read downlink meter (12 s)") }
                        Button(onClick = { runProbe(true) }, enabled = canStart,
                            modifier = Modifier.fillMaxWidth()) { Text("Send 0.6 s test tone") }
                        OutlinedButton(onClick = ::stopProbe, enabled = connected,
                            modifier = Modifier.fillMaxWidth()) { Text("Stop now") }
                        Card {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(if (running) "Test running" else "Test result", style = MaterialTheme.typography.titleMedium)
                                Text(probeText, fontFamily = FontFamily.Monospace)
                            }
                        }
                        Card {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Diagnostic details", style = MaterialTheme.typography.titleMedium)
                                Text(diagnosticText, fontFamily = FontFamily.Monospace)
                                OutlinedButton(onClick = {
                                    clipboard.setText(AnnotatedString("Diagnostics:\n$diagnosticText\n\nResult:\n$probeText"))
                                }) { Text("Copy diagnostic text") }
                            }
                        }
                        Text("No PCM is saved or sent anywhere. The test stops when you leave this screen, end the call, tap Stop or reach the time limit. Success needs confirmation by the remote listener.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        foreground = true
        // Update the call state after the user returns from the Phone app.
        if (connected && !busy && !running) refreshDiagnostics()
        handler.post(poll)
    }

    override fun onStop() {
        foreground = false
        consent = false
        handler.removeCallbacks(poll)
        stopProbe()
        super.onStop()
    }

    override fun onDestroy() {
        closed = true
        handler.removeCallbacks(poll)
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeRequestPermissionResultListener(permissionResult)
        val client = remote
        val serviceArgs = args
        worker.execute {
            runCatching { client?.stop() }
            if (serviceArgs != null) runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
        }
        worker.shutdown()
        super.onDestroy()
    }

    private fun connectOrRequest() {
        try {
            if (!Shizuku.pingBinder()) {
                connectionText = "Shizuku not running. Start it via wireless debugging."
                return
            }
            if (Shizuku.isPreV11() || Shizuku.getVersion() < 13) {
                connectionText = "Shizuku server v13+ required."
                return
            }
            if (Shizuku.getUid() != 2000) {
                connectionText = "Use Shizuku via wireless debugging / ADB (UID 2000), not root."
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) connectUserService()
            else if (Shizuku.shouldShowRequestPermissionRationale()) {
                connectionText = "Grant Phone Agent Lab permission in the Shizuku manager."
            } else Shizuku.requestPermission(42)
        } catch (e: Exception) {
            connectionText = "Shizuku error: ${e.javaClass.simpleName}: ${e.message}"
        }
    }

    private fun connectUserService() {
        if (closed || !foreground || boundRequested) return
        val serviceArgs = Shizuku.UserServiceArgs(ComponentName(this, CallProbeService::class.java))
            .daemon(false).processNameSuffix("probe").version(2)
        args = serviceArgs
        boundRequested = true
        busy = true
        connectionText = "Binding UserService..."
        try {
            Shizuku.bindUserService(serviceArgs, connection)
            handler.postDelayed({
                if (!closed && boundRequested && !connected) {
                    runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
                    resetConnection("UserService connection timed out. Check Shizuku and retry.")
                }
            }, 10_000)
        } catch (e: Exception) {
            resetConnection("Bind failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun resetConnection(message: String) {
        epoch++
        remote = null
        args = null
        boundRequested = false
        connected = false
        busy = false
        running = false
        consent = false
        connectionText = message
    }

    private fun disconnect() {
        val client = remote
        val serviceArgs = args
        resetConnection("Disconnected.")
        worker.execute {
            runCatching { client?.stop() }
            if (serviceArgs != null) runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
        }
    }

    private fun refreshDiagnostics() {
        val client = remote ?: return
        busy = true
        val generation = epoch
        worker.execute {
            val result = runCatching { client.diagnostics() }
            handler.post {
                if (!closed && epoch == generation) {
                    busy = false
                    diagnosticText = result.getOrElse { "Diagnostic failed: ${it.javaClass.simpleName}: ${it.message}" }
                }
            }
        }
    }

    private fun runProbe(tone: Boolean) {
        val client = remote ?: return
        if (!consent || !foreground || busy || running) return
        val chosenRoute = route
        val chosenRate = rate
        val generation = epoch
        busy = true
        probeText = "Sending test request..."
        worker.execute {
            val result = runCatching {
                check(foreground) { "The test screen is no longer visible" }
                if (tone) client.playTone(chosenRoute, chosenRate, ownerToken)
                else client.startMeter(chosenRoute, chosenRate, ownerToken)
            }
            handler.post {
                if (!closed && generation == epoch) {
                    busy = false
                    probeText = result.getOrElse { "Probe failed: ${it.javaClass.simpleName}: ${it.message}" }
                }
            }
        }
    }

    private fun stopProbe() {
        val client = remote ?: return
        if (closed) return
        worker.execute { runCatching { client.stop() } }
    }
}
