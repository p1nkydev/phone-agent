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

class OpenAiVoiceEngine : VoiceEngine {
    override fun run(audio: CallAudio, key: String, model: String, profile: AssistantProfile, task: String,
                     cancelled: AtomicBoolean, deadline: Long, update: (String) -> Unit): CallResult =
        if (VoiceModel.fromApiName(model) == VoiceModel.LIVE)
            LiveCall(audio, key, profile, task, cancelled, deadline, update).run()
        else RealtimeCall(audio, key, model, profile, task, cancelled, deadline, update).run()
}
