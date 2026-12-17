package dev.phoneagent.shellruntime

import java.net.InetAddress

/** The address check is independent of Android NSD so it can be unit-tested. */
internal object LocalAdbEndpoint {
    fun port(port: Int, advertisedAddresses: List<InetAddress>, localAddresses: List<InetAddress>): Int? {
        if (!LaunchProtocol.port(port)) return null
        val belongsToPhone = advertisedAddresses.any { address ->
            !address.isAnyLocalAddress && (address.isLoopbackAddress ||
                localAddresses.any { local -> address.address.contentEquals(local.address) })
        }
        return port.takeIf { belongsToPhone }
    }
}
