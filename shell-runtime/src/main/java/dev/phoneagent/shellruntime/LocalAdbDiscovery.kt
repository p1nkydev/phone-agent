package dev.phoneagent.shellruntime

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ext.SdkExtensions
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal enum class AdbAdvertisement(val serviceType: String) {
    PAIRING("_adb-tls-pairing._tcp."),
    CONNECTION("_adb-tls-connect._tcp.");

    fun matches(type: String?) =
        type?.trimEnd('.')?.equals(serviceType.trimEnd('.'), ignoreCase = true) == true
}

internal class AdbDiscoveryException(val advertisement: AdbAdvertisement) :
    IllegalStateException("Local ADB advertisement unavailable")

/**
 * Bounded DNS-SD discovery. Resolve every candidate instead of dropping local
 * advertisements while another device is being resolved. Never connect to an
 * advertised network host: the result is a port for the fixed loopback address.
 */
@Suppress("DEPRECATION")
internal object LocalAdbDiscovery {
    fun port(context: Context, advertisement: AdbAdvertisement = AdbAdvertisement.CONNECTION): Int {
        val nsd = requireNotNull(context.getSystemService(NsdManager::class.java))
        val local = NetworkInterface.getNetworkInterfaces()?.let { interfaces ->
            Collections.list(interfaces).flatMap { Collections.list(it.inetAddresses) }
        }.orEmpty()
        // API introduced in Android 14 and backported to T extension 7.
        val modern = Build.VERSION.SDK_INT >= 34 ||
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 7
        // Older NSD implementations need a multicast lock. No persistent Wi-Fi lock.
        val multicast = if (!modern) runCatching {
            context.applicationContext.getSystemService(WifiManager::class.java)
                ?.createMulticastLock("PhoneAgentDiscovery")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }.getOrNull() else null

        try {
            // Modern service-info callbacks return all resolved addresses. Fall
            // back to serialized legacy one-shot resolution if no result arrives.
            val found = if (modern) {
                discover(nsd, local, advertisement, modern = true, timeoutMs = 5_000)
                    ?: discover(nsd, local, advertisement, modern = false, timeoutMs = 3_000)
            } else discover(nsd, local, advertisement, modern = false, timeoutMs = 8_000)
            return found ?: throw AdbDiscoveryException(advertisement)
        } finally {
            runCatching { multicast?.release() }
        }
    }

    private fun discover(
        nsd: NsdManager,
        local: List<java.net.InetAddress>,
        advertisement: AdbAdvertisement,
        modern: Boolean,
        timeoutMs: Long
    ): Int? {
        val lock = Any()
        val found = AtomicInteger()
        val waiting = CountDownLatch(1)
        val callbacks = mutableMapOf<String, NsdManager.ServiceInfoCallback>()
        val queue = ArrayDeque<NsdServiceInfo>()
        val seen = mutableSetOf<String>()
        val direct = Executor { runnable -> runnable.run() }
        var closed = false
        var resolving = false

        fun key(info: NsdServiceInfo) = "${info.serviceName}|${info.network}"

        fun accept(info: NsdServiceInfo) {
            if (!advertisement.matches(info.serviceType)) return
            val addresses = if (modern) runCatching { info.hostAddresses }.getOrDefault(emptyList())
                else listOfNotNull(info.host)
            val port = LocalAdbEndpoint.port(info.port, addresses, local) ?: return
            if (!closed && found.compareAndSet(0, port)) waiting.countDown()
        }

        fun resolveNext() {
            while (!closed && found.get() == 0 && !resolving && queue.isNotEmpty()) {
                val info = queue.removeFirst()
                resolving = true
                try {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) {
                            synchronized(lock) { resolving = false; resolveNext() }
                        }
                        override fun onServiceResolved(service: NsdServiceInfo) {
                            synchronized(lock) {
                                if (!closed) accept(service)
                                resolving = false
                                resolveNext()
                            }
                        }
                    })
                } catch (_: Exception) { resolving = false }
            }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, errorCode: Int) { waiting.countDown() }
            override fun onStopDiscoveryFailed(type: String, errorCode: Int) { waiting.countDown() }
            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(lock) {
                    val serviceKey = key(info)
                    seen.remove(serviceKey)
                    callbacks.remove(serviceKey)?.let { callback ->
                        runCatching { nsd.unregisterServiceInfoCallback(callback) }
                    }
                    queue.removeAll { key(it) == serviceKey }
                }
            }
            override fun onServiceFound(info: NsdServiceInfo) {
                synchronized(lock) {
                    if (closed || found.get() != 0 || !advertisement.matches(info.serviceType)) return
                    val serviceKey = key(info)
                    if (!seen.add(serviceKey)) return
                    if (!modern) {
                        // Keep candidates queued while NSD permits only one legacy resolve.
                        queue.addLast(info)
                        resolveNext()
                        return
                    }
                    val callback = object : NsdManager.ServiceInfoCallback {
                        override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                            synchronized(lock) { callbacks.remove(serviceKey) }
                        }
                        override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                            synchronized(lock) { if (!closed) accept(serviceInfo) }
                        }
                        override fun onServiceLost() {}
                        override fun onServiceInfoCallbackUnregistered() {}
                    }
                    callbacks[serviceKey] = callback
                    try { nsd.registerServiceInfoCallback(info, direct, callback) }
                    catch (_: Exception) { callbacks.remove(serviceKey) }
                }
            }
        }
        try {
            nsd.discoverServices(advertisement.serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            waiting.await(timeoutMs, TimeUnit.MILLISECONDS)
            return found.get().takeIf(LaunchProtocol::port)
        } catch (_: IllegalArgumentException) {
            return null
        } catch (_: IllegalStateException) {
            return null
        } finally {
            // Ignore callbacks from the previous round after cleanup starts.
            val toUnregister = synchronized(lock) {
                closed = true
                callbacks.values.toList().also { callbacks.clear(); queue.clear() }
            }
            runCatching { nsd.stopServiceDiscovery(listener) }
            toUnregister.forEach { callback -> runCatching { nsd.unregisterServiceInfoCallback(callback) } }
        }
    }
}
