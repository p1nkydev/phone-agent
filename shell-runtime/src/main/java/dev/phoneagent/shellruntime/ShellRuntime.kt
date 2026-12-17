package dev.phoneagent.shellruntime

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * UI-controlled, localhost-only ADB bootstrapper. No background/boot auto-start.
 * ADB is disconnected immediately after the one-shot Binder handoff.
 */
object ShellRuntime {
    data class State(val paired: Boolean = false, val running: Boolean = false,
                     val busy: Boolean = false, val message: String = "Не налаштовано")
    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()
    private val lock = Any()
    private data class Pending(val token: String, val expires: Long,
                               val latch: CountDownLatch = CountDownLatch(1))
    @Volatile private var pending: Pending? = null
    @Volatile private var remote: IBinder? = null
    private val owner = Binder()

    fun initialize(context: Context) {
        val paired = LocalAdbIdentity.paired(context)
        mutableState.update { it.copy(paired = paired, running = binder() != null,
            message = if (!it.busy && !it.running && paired && it.message == "Не налаштовано") "Сполучено. Запусти shell." else it.message) }
    }

    fun binder(): IBinder? = remote?.takeIf { it.isBinderAlive }

    private fun begin(message: String): Boolean = synchronized(lock) {
        if (mutableState.value.busy) return false
        mutableState.update { it.copy(busy = true, message = message) }
        true
    }

    /** The code is always entered by the user from Android's pairing dialog.
     * Resolve only an advertised localhost port and immediately bootstrap on success.
     * Completion runs on the worker (or immediately if the operation cannot start).
     */
    fun pairAuto(context: Context, code: String, done: (Boolean) -> Unit = {}) =
        pairWithPort(context, code, { LocalAdbDiscovery.port(context.applicationContext, AdbAdvertisement.PAIRING) }, done)

    fun pair(context: Context, port: Int, code: String, done: (Boolean) -> Unit = {}) {
        if (!LaunchProtocol.port(port)) {
            mutableState.update { it.copy(message = "Введи порт сполучення з Wireless debugging.") }
            done(false); return
        }
        pairWithPort(context, code, { port }, done)
    }

    private fun pairWithPort(
        context: Context, code: String, resolvePort: () -> Int, done: (Boolean) -> Unit
    ) {
        if (!LaunchProtocol.code(code)) {
            mutableState.update { it.copy(message = "Введи шестизначний код з Android.") }
            done(false); return
        }
        if (binder() != null) { done(true); return }
        if (!begin("Шукаю локальний порт сполучення…")) { done(false); return }
        val app = context.applicationContext
        Thread({
            var pairedNow = false
            try {
                checkSupportedDevice(app)
                val port = resolvePort()
                mutableState.update { it.copy(message = "Сполучення з локальним ADB…") }
                val adb = LocalAdbIdentity(app, create = true)
                try {
                    check(adb.pair(LaunchProtocol.HOST, port, code)) { "Pairing failed" }
                    check(LocalAdbIdentity.recordPaired(app))
                    pairedNow = true
                    mutableState.update { it.copy(paired = true, message = "Сполучено. Шукаю порт запуску…") }
                } finally { runCatching { adb.disconnect() } }
                // Stay busy from discovery through the verified Binder handoff.
                launchOnWorker(app) { LocalAdbDiscovery.port(app, AdbAdvertisement.CONNECTION) }
            } catch (e: Throwable) {
                mutableState.update { it.copy(running = binder() != null, message = when {
                    binder() != null -> "Shell активний (UID 2000)."
                    pairedNow -> launchError(e)
                    e is AdbDiscoveryException ->
                        "Не вдалося знайти порт сполучення. Залиши діалог Android відкритим і у сповіщенні введи порт та новий код."
                    else -> "Не вдалося сполучити: ${errorKind(e)}. Відкрий новий код Android і повтори."
                }) }
            } finally {
                mutableState.update { it.copy(busy = false) }
                done(binder() != null)
            }
        }, "phone-agent-adb-pair").start()
    }

    fun start(context: Context, port: Int, done: (Boolean) -> Unit = {}) {
        if (!LaunchProtocol.port(port)) {
            mutableState.update { it.copy(message = "Введи порт підключення з Wireless debugging.") }
            done(false); return
        }
        startWithPort(context, { port }, done)
    }

    /** Automatic reconnect never arms a receiver or places a call. */
    fun startAuto(context: Context, done: (Boolean) -> Unit = {}) =
        startWithPort(context, { LocalAdbDiscovery.port(context.applicationContext, AdbAdvertisement.CONNECTION) }, done)

    private fun startWithPort(context: Context, resolvePort: () -> Int, done: (Boolean) -> Unit) {
        if (binder() != null) { done(true); return }
        if (!begin("Шукаю локальний порт підключення…")) { done(false); return }
        val app = context.applicationContext
        Thread({
            try { launchOnWorker(app, resolvePort) }
            catch (e: Throwable) {
                mutableState.update { it.copy(running = binder() != null, message =
                    if (binder() != null) "Shell активний (UID 2000)." else launchError(e)) }
            } finally {
                mutableState.update { it.copy(busy = false) }
                done(binder() != null)
            }
        }, "phone-agent-adb-start").start()
    }

    private fun checkSupportedDevice(app: Context) {
        check(app.packageName == LaunchProtocol.APP)
        check(android.os.Process.myUid() / 100000 == 0) { "Primary user only" }
    }

    private fun launchError(e: Throwable): String =
        if (e is AdbDiscoveryException)
            "Не знайдено порт підключення. Увімкни Wireless debugging або введи порт вручну."
        else "Не вдалося запустити доступ: ${errorKind(e)}. Перевір Wireless debugging або сполучи пристрій повторно."

    private fun launchOnWorker(app: Context, resolvePort: () -> Int) {
        var request: Pending? = null
        try {
            check(LocalAdbIdentity.paired(app)) { "Not paired" }
            checkSupportedDevice(app)
            val port = resolvePort()
            mutableState.update { it.copy(message = "Запускаю доступ до телефону…") }
            val adb = LocalAdbIdentity(app, create = false)
            try {
                check(adb.connect(LaunchProtocol.HOST, port)) { "ADB connection failed" }
                val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val token = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
                bytes.fill(0)
                val launch = Pending(token, SystemClock.elapsedRealtime() + 25_000L)
                request = launch
                synchronized(lock) { pending = launch }
                adb.openStream("shell:").use { stream ->
                    val command = LaunchProtocol.launchCommand(app.applicationInfo.sourceDir, token)
                    val commandBytes = command.toByteArray(Charsets.UTF_8)
                    try { stream.write(commandBytes, 0, commandBytes.size); stream.flush() }
                    finally { commandBytes.fill(0) }
                    check(launch.latch.await(22, TimeUnit.SECONDS) && binder() != null) { "Binder handoff timeout" }
                }
            } finally { runCatching { adb.disconnect() } }
            mutableState.update { it.copy(running = binder() != null, message =
                if (binder() != null) "Телефон готовий. Wireless debugging можна вимкнути."
                else "Доступ до телефону завершився.") }
        } finally {
            synchronized(lock) { if (pending === request) pending = null }
        }
    }

    internal fun acceptHandoff(token: String, service: IBinder): IBinder? = synchronized(lock) {
        val expected = pending ?: return null
        if (SystemClock.elapsedRealtime() > expected.expires ||
            !LaunchProtocol.nonce(token) || !MessageDigest.isEqual(token.toByteArray(), expected.token.toByteArray()) ||
            remote?.isBinderAlive == true || !service.isBinderAlive ||
            runCatching { service.interfaceDescriptor }.getOrNull() != LaunchProtocol.DESCRIPTOR) return null
        // One-time handoff. Only the owner process keeps a reference to the service.
        val death = IBinder.DeathRecipient {
            synchronized(lock) {
                if (remote === service) {
                    remote = null
                    mutableState.update { it.copy(running = false, message = "Shell завершився. Запусти повторно.") }
                }
            }
        }
        try { service.linkToDeath(death, 0) } catch (_: Exception) { return null }
        remote = service
        pending = null
        expected.latch.countDown()
        mutableState.update { it.copy(running = true, message = "Shell активний (UID 2000).") }
        owner
    }

    /** Caller supplies the existing narrow IAgentCall.destroy() operation. */
    fun stop(destroy: (IBinder) -> Unit) {
        val service = binder() ?: return
        if (!begin("Зупиняю shell…")) return
        Thread({
            try { runCatching { destroy(service) }; repeat(20) {
                if (!service.isBinderAlive) return@repeat
                Thread.sleep(50)
            } } finally {
                synchronized(lock) {
                    if (!service.isBinderAlive && remote === service) remote = null
                }
                mutableState.update { it.copy(busy = false, running = binder() != null,
                    message = if (binder() == null) "Shell зупинено." else "Не вдалося підтвердити зупинку shell.") }
            }
        }, "phone-agent-shell-stop").start()
    }

    private fun errorKind(e: Throwable): String =
        if (e is IllegalStateException && e.message == "Binder handoff timeout") "binder_timeout"
        else e.javaClass.simpleName.take(60)
}

