package dev.phoneagent.shellruntime

import org.junit.Assert.*
import org.junit.Test

class LaunchProtocolTest {
    @Test fun strictPairingInput() {
        assertEquals(LaunchProtocol.PairReply(null, "012345"), LaunchProtocol.parsePairReply("012345"))
        assertEquals(LaunchProtocol.PairReply(null, "012345"), LaunchProtocol.parsePairReply(" 012345 "))
        assertEquals(LaunchProtocol.PairReply(34567, "012345"), LaunchProtocol.parsePairReply("34567 012345"))
        assertNull(LaunchProtocol.parsePairReply("12345"))
        assertNull(LaunchProtocol.parsePairReply("1234567"))
        assertNull(LaunchProtocol.parsePairReply("01234a"))
        assertNull(LaunchProtocol.parsePairReply("012345;cmd"))
        assertNull(LaunchProtocol.parsePairReply("34567 12345"))
        assertNull(LaunchProtocol.parsePairReply("localhost 34567 012345"))
        assertNull(LaunchProtocol.parsePairReply("34567 012345; cmd"))
        assertNull(LaunchProtocol.parsePairReply("80 012345"))
        assertNull(LaunchProtocol.parsePairReply("70000 012345"))
    }
    @Test fun fixedLocalCommand() {
        val command = LaunchProtocol.launchCommand("/data/app/~~abc/dev.phoneagent.lab-abc/base.apk", "a".repeat(64))
        assertTrue(command.contains("dev.phoneagent.shellruntime.ShellEntry"))
        assertTrue(command.contains("dev.phoneagent.lab:embedded_shell"))
        assertEquals("127.0.0.1", LaunchProtocol.HOST)
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsShellMetacharactersInToken() {
        LaunchProtocol.launchCommand("/data/app/abc/base.apk", "a; id")
    }
}

