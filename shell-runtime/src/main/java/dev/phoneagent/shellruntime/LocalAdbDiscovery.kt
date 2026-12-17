package dev.phoneagent.shellruntime

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

/** Only accept an advertised endpoint belonging to this phone. ADB still connects to loopback. */
@Suppress("DEPRECATION")
internal object LocalAdbDiscovery {
    fun port(context: Context): Int {
        val nsd = requireNotNull(context.getSystemService(NsdManager::class.java))
        val addresses = Collections.list(NetworkInterface.getNetworkInterfaces())
            .flatMap { Collections.list(it.inetAddresses) }.map { it.hostAddress?.substringBefore('%') }.toSet()
        val found = AtomicInteger()
        val waiting = CountDownLatch(1)
        val resolving = AtomicBoolean(false)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, errorCode: Int) { waiting.countDown() }
            override fun onStopDiscoveryFailed(type: String, errorCode: Int) { waiting.countDown() }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                if (found.get() != 0 || !resolving.compareAndSet(false, true)) return
                try {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) { resolving.set(false) }
                        override fun onServiceResolved(service: NsdServiceInfo) {
                            val host = service.host
                            if (host != null && (host.isLoopbackAddress || host.hostAddress?.substringBefore('%') in addresses) &&
                                LaunchProtocol.port(service.port)) {
                                found.set(service.port); waiting.countDown()
                            }
                            resolving.set(false)
                        }
                    })
                } catch (_: Exception) { resolving.set(false) }
            }
        }
        try {
            nsd.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
            waiting.await(8, TimeUnit.SECONDS)
            check(LaunchProtocol.port(found.get())) { "No local ADB advertisement" }
            return found.get()
        } finally { runCatching { nsd.stopServiceDiscovery(listener) } }
    }
}
