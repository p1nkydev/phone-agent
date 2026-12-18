package dev.phoneagent.voice

import dev.phoneagent.domain.*
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object VoiceSocket {
    fun newClient() = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS).pingInterval(15, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
}

internal interface VoiceCall : PreparedVoice {
    /** Start network setup without accessing telephone audio. */
    fun connect()
    fun connectionFailed(): Boolean
}

class OpenAiVoiceEngine : VoiceEngine {
    override fun prepare(audio: CallAudio, key: String, model: String, profile: AssistantProfile, task: String,
                         openingMode: OpeningMode, cancelled: AtomicBoolean, deadline: Long,
                         update: (String) -> Unit): PreparedVoice {
        fun create(): VoiceCall = if (VoiceModel.fromApiName(model) == VoiceModel.LIVE)
            LiveCall(audio, key, profile, task, openingMode, cancelled, deadline, update)
        else RealtimeCall(audio, key, model, profile, task, openingMode, cancelled, deadline, update)
        fun start(): VoiceCall = create().also {
            try { it.connect() } catch (e: Exception) { it.close(); throw e }
        }
        return object : PreparedVoice {
            private var call = start()
            override fun run(): CallResult {
                if (cancelled.get() || audio.state() != "active") return CallResult("cancelled", "Call ended before voice startup.")
                // One cold retry only if the warmed transport died before answer.
                // Never repeat dialing, nor replay a spoken response.
                if (call.connectionFailed()) {
                    call.close()
                    update("retrying_ai_connection")
                    call = start()
                }
                return call.run()
            }
            override fun close() = call.close()
        }
    }
}
