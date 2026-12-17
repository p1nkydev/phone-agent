package dev.phoneagent.data

import dev.phoneagent.domain.*
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class UnpairedException : IOException("bridge_unauthorized")
class HttpStatusException(val status: Int) : IOException("http_$status")

/** Only the fixed existing Site origin receives Site/device credentials. */
class BridgeClient {
    fun request(credentials: DeviceCredentials, body: JSONObject): JSONObject {
        val connection = (URL("${BridgeStorage.SITE}/api/device").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false
            connectTimeout = 7_000; readTimeout = 7_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer ${credentials.deviceToken}")
            setRequestProperty("OAI-Sites-Authorization", "Bearer ${credentials.siteToken}")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code == 401 || code == 403) throw UnpairedException()
            if (code !in 200..299) throw HttpStatusException(code)
            val bytes = connection.inputStream.use { it.readNBytes(16385) }
            check(bytes.size <= 16384)
            return JSONObject(bytes.toString(Charsets.UTF_8))
        } finally { connection.disconnect() }
    }
    fun poll(credentials: DeviceCredentials, locked: Boolean, callReady: Boolean) =
        request(credentials, JSONObject().put("action", "poll").put("locked", locked).put("call_ready", callReady))
    fun ack(credentials: DeviceCredentials, id: String, locked: Boolean) =
        request(credentials, JSONObject().put("action", "ack").put("id", id).put("locked", locked)).optBoolean("ok")
    fun claim(credentials: DeviceCredentials, id: String, seconds: Int) =
        request(credentials, JSONObject().put("action", "start_call").put("id", id).put("max_seconds", seconds))
    fun progress(credentials: DeviceCredentials, id: String, status: String) =
        request(credentials, JSONObject().put("action", "call_progress").put("id", id).put("status", status))
    fun finish(credentials: DeviceCredentials, id: String, result: CallResult): Boolean =
        request(credentials, JSONObject().put("action", "finish_call").put("id", id).put("result",
            JSONObject().put("status", result.status).put("summary", result.summary.take(700)).apply {
                result.diagnostics?.let { put("diagnostics", it.take(220)) }
            })).optBoolean("ok")
}

/** Free metadata check. No model session, inference, audio, or generation. */
class OpenAiAccessCheck {
    fun check(key: String, model: String): Int {
        val allowed = VoiceModel.fromApiName(model).apiName
        val connection = (URL("https://api.openai.com/v1/models/$allowed").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; instanceFollowRedirects = false
            connectTimeout = 7_000; readTimeout = 7_000
            setRequestProperty("Authorization", "Bearer $key")
        }
        return try { connection.responseCode } finally { connection.disconnect() }
    }
}
