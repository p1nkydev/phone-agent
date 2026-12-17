package dev.phoneagent.telephony

import android.content.Context
import android.os.Binder
import android.os.SystemClock
import android.telephony.TelephonyManager
import dev.phoneagent.domain.*
import dev.phoneagent.lab.IAgentCall
import dev.phoneagent.shellruntime.ShellRuntime

class AndroidTelephony(private val context: Context) : TelephonyGateway {
    override fun connect(): PhoneCallPort? = ShellRuntime.binder()?.let { BinderPort(IAgentCall.Stub.asInterface(it)) }
    override fun isEmergency(number: String): Boolean {
        require(CallPolicy.allowed(number))
        val manager = requireNotNull(context.getSystemService(TelephonyManager::class.java))
        return manager.isEmergencyNumber(number) || manager.isEmergencyNumber("0" + number.substring(4))
    }
    private class BinderPort(private val remote: IAgentCall) : PhoneCallPort {
        private val owner = Binder()
        override fun isAlive() = remote.asBinder().isBinderAlive
        override fun preflight() = remote.preflight()
        override fun diagnostics() = remote.diagnostics()
        override fun state() = remote.state()
        override fun dial(number: String, seconds: Int, nonEmergency: Boolean) = remote.dial(number, seconds, owner, nonEmergency)
        override fun openAudio() = remote.openAudio()
        override fun readPcm() = remote.readPcm()
        override fun writePcm(bytes: ByteArray) = remote.writePcm(bytes)
        override fun clearOutput() = remote.clearOutput()
        override fun stop() = remote.stop()
    }
}
object AndroidMonotonicClock : MonotonicClock {
    override fun now() = SystemClock.elapsedRealtime()
    override fun sleep(ms: Long) = Thread.sleep(ms)
}
