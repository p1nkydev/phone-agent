package dev.phoneagent.shellruntime

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class LocalAdbEndpointTest {
    private fun addr(ip: String) = InetAddress.getByName(ip)

    @Test fun acceptsOnlyOwnedAddressOrLoopback() {
        val local = listOf(addr("192.0.2.10"), addr("2001:db8::10"))
        assertEquals(44321, LocalAdbEndpoint.port(44321, listOf(addr("192.0.2.10")), local))
        assertEquals(44321, LocalAdbEndpoint.port(44321, listOf(addr("2001:db8::10")), local))
        assertEquals(44321, LocalAdbEndpoint.port(44321, listOf(addr("127.0.0.1")), local))
        // Android can return IPv6 and IPv4 together. Do not lose our local address.
        assertEquals(44321, LocalAdbEndpoint.port(44321, listOf(addr("2001:db8::99"), addr("192.0.2.10")), local))
        assertNull(LocalAdbEndpoint.port(44321, listOf(addr("192.0.2.11")), local))
        assertNull(LocalAdbEndpoint.port(44321, listOf(addr("0.0.0.0")), local))
        assertNull(LocalAdbEndpoint.port(44321, emptyList(), local))
        assertNull(LocalAdbEndpoint.port(80, local, local))
    }

    @Test fun separatesPairingAndConnectionAdvertisements() {
        assertTrue(AdbAdvertisement.PAIRING.matches("_adb-tls-pairing._tcp."))
        assertTrue(AdbAdvertisement.PAIRING.matches("_adb-tls-pairing._tcp"))
        assertFalse(AdbAdvertisement.PAIRING.matches("_adb-tls-connect._tcp."))
        assertFalse(AdbAdvertisement.CONNECTION.matches("_adb-tls-pairing._tcp."))
        assertTrue(AdbAdvertisement.CONNECTION.matches("_adb-tls-connect._tcp."))
    }
}
