package dev.phoneagent.lab

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.URI
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.*
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal class RockIssue(val hint: String) : Exception()
internal val rng = SecureRandom()
internal fun md5raw(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray())
internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
internal fun ByteArray.b64() = Base64.getEncoder().encodeToString(this)
internal fun host(uri: URI): String {
    val h = requireNotNull(uri.host)
    require(uri.userInfo == null && h.endsWith(".roborock.com"))
    return h
}

// Only the device-specific session is persisted. No email, code or raw login response.
internal class RockVault(context: Context, namespace: String = "rock") {
    private val prefs = context.getSharedPreferences("${namespace}_v1", Context.MODE_PRIVATE)
    private val alias = "personal.agent.$namespace.v1"
    val paired get() = prefs.contains("session")
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return ks.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            generateKey()
        }
    }
    fun save(data: JSONObject) {
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.ENCRYPT_MODE, key())
        val bytes = aes.iv + aes.doFinal(data.toString().toByteArray())
        check(prefs.edit().putString("session", bytes.b64()).commit())
    }
    fun read(): JSONObject {
        val bytes = Base64.getDecoder().decode(requireNotNull(prefs.getString("session", null)))
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return JSONObject(String(aes.doFinal(bytes,12,bytes.size-12), Charsets.UTF_8))
    }
    fun forget() {
        check(prefs.edit().clear().commit())
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }
}

internal class RockLogin(private val email: String) {
    private val client = md5raw(email + ByteArray(16).also(rng::nextBytes).hex()).b64()
    private var base = "https://usiot.roborock.com"
    private fun request(url: String, auth: String? = null, regional: Boolean = true): JSONObject {
        val uri = URI(url)
        host(uri)
        require(uri.scheme == "https")
        val c = uri.toURL().openConnection() as HttpsURLConnection
        try {
            c.connectTimeout = 9000
            c.readTimeout = 12000
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.requestMethod = if (auth == null) "POST" else "GET"
            if (regional) c.setRequestProperty("header_clientid",client)
            if (auth != null) c.setRequestProperty("Authorization",auth)
            if (c.responseCode !in 200..299) throw RockIssue("Roborock · HTTP ${c.responseCode}")
            val response = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            if (!regional) return response.getJSONObject("result")
            val code = response.getInt("code")
            if (code != 200) throw RockIssue(when(code) {
                2018 -> "Перевір код із листа."
                9002 -> "Забагато запитів. Спробуй пізніше."
                2008 -> "Не знайдено акаунт з цією поштою."
                3006,3009 -> "Прийми умови у застосунку Roborock."
                else -> "Roborock · помилка $code"
            })
            return response
        } finally { c.disconnect() }
    }
    private fun escape(s: String) = URLEncoder.encode(s,"UTF-8")
    fun send() {
        val address = escape(email)
        base = request("$base/api/v1/getUrlByEmail?email=$address&needtwostepauth=false",regional=true)
            .getJSONObject("data").getString("url").trimEnd('/')
        request("$base/api/v1/sendEmailCode?username=$address&type=auth")
    }
    fun login(code: String): JSONObject {
        val data = request("$base/api/v1/loginWithCode?username=${escape(email)}&verifycode=${escape(code)}&verifycodetype=AUTH_EMAIL_CODE")
            .getJSONObject("data")
        val id = request("$base/api/v1/getHomeDetail",data.getString("token")).getJSONObject("data").getString("rrHomeId")
        val rr = data.getJSONObject("rriot")
        val path = "/v3/user/homes/$id"
        val u = rr.getString("u")
        val s = rr.getString("s")
        val nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(6).also(rng::nextBytes))
        val ts = System.currentTimeMillis()/1000
        val signature = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(rr.getString("h").toByteArray(),"HmacSHA256"))
            doFinal("$u:$s:$nonce:$ts:${md5raw(path).hex()}::".toByteArray()).b64()
        }
        val auth = """Hawk id="$u",s="$s",ts="$ts",nonce="$nonce",mac="$signature"""".trim()
        val ref = rr.getJSONObject("r")
        val home = request(ref.getString("a").trimEnd('/')+path, auth, false)
        fun rows(key: String) = home.optJSONArray(key)?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()
        val products = rows("products").filter { it.optString("model")=="roborock.vacuum.s5e" }.map { it.getString("id") }
        val device = (rows("devices")+rows("receivedDevices")).singleOrNull { it.optString("productId") in products }
            ?: throw RockIssue("Потрібен один S5 Max у домі Roborock.")
        val names = JSONObject()
        rows("rooms").forEach { names.put(it.getString("id"),it.optString("name")) }
        return JSONObject().put("u",u).put("s",s).put("k",rr.getString("k")).put("mqtt",ref.getString("m"))
            .put("duid",device.getString("duid")).put("key",device.getString("localKey")).put("names",names)
    }
}
