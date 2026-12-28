package dev.phoneagent.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Base64
import dev.phoneagent.domain.*
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Run on an interruptible worker. Only output audio, no capture, telephony or tools. */
object VoicePreview {
    private const val SAMPLE = "Привіт. Як у тебе справи? Я хотіла запитати, які плани на вечір."
    private const val RATE = 24000

    fun play(key: String, draft: AssistantProfile, model: VoiceModel) {
        val live = model == VoiceModel.LIVE
        val url = if (live) "wss://api.openai.com/v1/live/sessions"
            else "wss://api.openai.com/v1/realtime?model=" + model.apiName
        val voice = VoiceCatalog.select(model.apiName, draft.voice)
        val format = JSONObject().put("type", "audio/pcm").put("rate", RATE)
        val output = JSONObject().put("voice", voice)
        val session = JSONObject().put("instructions", SpokenStyle.forProfile(draft) +
            " This is a voice sample. Say only the following Ukrainian line once, immediately, then remain silent: " + SAMPLE)
        if (live) {
            val greeting = JSONObject().put("role", "developer").put("type", "message")
                .put("content", JSONArray().put(JSONObject().put("type", "input_text")
                    .put("text", "Speak immediately in Ukrainian. Say only: $SAMPLE Then pause and listen.")))
            session.put("input", JSONArray().put(greeting)).put("model", model.apiName).put("store", false)
                .put("audio", JSONObject().put("format", format).put("output", output))
                .put("delegation", JSONObject().put("type", "client"))
        } else {
            session.put("type", "realtime").put("output_modalities", JSONArray(listOf("audio")))
                .put("audio", JSONObject().put("output", output.put("format", format)))
        }
        val request = Request.Builder().url(url).header("Authorization", "Bearer " + key).build()
        val client = VoiceSocket.newClient()
        val queue = ArrayBlockingQueue<String>(128)
        val stopped = AtomicBoolean()
        var socket: WebSocket? = null
        var player: AudioTrack? = null
        try {
            val ws = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!webSocket.send(JSONObject().put("type", if (live) "session.start" else "session.update")
                            .put("session", session).toString())) stopped.set(true)
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.length > 400000 || !queue.offer(text)) stopped.set(true)
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { stopped.set(true) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { stopped.set(true) }
            })
            socket = ws
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(RATE, AudioTrack.getMinBufferSize(RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                .setTransferMode(AudioTrack.MODE_STREAM).build()
            player = track
            val until = SystemClock.elapsedRealtime() + 16000L
            var samples = 0
            var quiet = 0
            var audible = false
            // Live advances on input frames. Pace synthetic silence without opening a microphone.
            val silence = JSONObject().put("type", "session.input_audio.append")
                .put("audio", Base64.encodeToString(ByteArray(RATE / 5), Base64.NO_WRAP)).toString()
            var nextFrame = Long.MAX_VALUE
            var started = false
            track.play()
            while (SystemClock.elapsedRealtime() < until && samples < RATE * 10) {
                val now = SystemClock.elapsedRealtime()
                if (live && now >= nextFrame) {
                    check(ws.send(silence))
                    nextFrame = now + 100L
                }
                val raw = queue.poll(minOf(100L, nextFrame - now), TimeUnit.MILLISECONDS)
                if (raw == null) {
                    if (stopped.get()) break
                    continue
                }
                val msg = JSONObject(raw)
                when (msg.optString("type")) {
                    "session.started" -> nextFrame = SystemClock.elapsedRealtime()
                    "session.updated" -> if (!live && !started) {
                        started = true
                        check(ws.send(JSONObject().put("type", "response.create").toString()))
                    }
                    "session.output_audio.delta", "response.output_audio.delta" -> {
                        val bytes = Base64.decode(msg.getString("delta"), Base64.DEFAULT)
                        try {
                            for (i in 1 until bytes.size step 2) {
                                val value = (bytes[i].toInt() shl 8) or (bytes[i - 1].toInt() and 255)
                                if (kotlin.math.abs(value) > 150) { audible = true; quiet = 0 }
                                else quiet++
                            }
                            if (live && !audible) continue
                            var offset = 0
                            while (offset < bytes.size && SystemClock.elapsedRealtime() < until) {
                                val n = track.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                                check(n >= 0)
                                if (n == 0) Thread.sleep(10)
                                offset += n
                            }
                            samples += offset / 2
                            if (live && quiet > RATE) break
                        } finally { bytes.fill(0) }
                    }
                    "error" -> error("Preview unavailable")
                    "response.done", "session.closed" -> break
                }
            }
            check(samples > 0 && audible)
            while (track.playbackHeadPosition < samples && SystemClock.elapsedRealtime() < until) Thread.sleep(15)
        } finally {
            socket?.cancel()
            player?.release()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }
}
