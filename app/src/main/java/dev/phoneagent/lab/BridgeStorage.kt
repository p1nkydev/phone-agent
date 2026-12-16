package dev.phoneagent.lab

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal data class DeviceCredentials(val deviceId: String, val deviceToken: String, val siteToken: String)

/** The private Site tokens never leave this app unencrypted except on the pinned Site HTTPS origin. */
internal class BridgeStorage(context: Context) {
    private val prefs = context.getSharedPreferences("phone_agent_bridge", Context.MODE_PRIVATE)
    companion object {
        const val MODEL_QUALITY = "gpt-realtime-2.1"
        const val MODEL_ECONOMY = "gpt-realtime-2.1-mini"
        const val SITE = "https://kirilo-phone-agent-bridge.blonddahlia4.chatgpt.site"
        private const val ALIAS = "phone_agent_bridge_storage_v1"
        private const val FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, FLAGS)
        private fun decode(value: String) = Base64.decode(value, FLAGS)
    }
    @Synchronized private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }
    private fun put(name: String, bytes: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val packed = cipher.iv + cipher.doFinal(bytes)
        check(prefs.edit().putString(name, encode(packed)).commit()) { "Could not store credentials" }
    }
    private fun get(name: String): ByteArray? {
        val packed = prefs.getString(name, null)?.let(::decode) ?: return null
        require(packed.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
        return cipher.doFinal(packed.copyOfRange(12, packed.size))
    }
    fun beginPairing(): String {
        val random = ByteArray(32).also { SecureRandom().nextBytes(it) }
        try { put("pending", random); return "$SITE/#pair=${encode(random)}" }
        finally { random.fill(0) }
    }
    fun acceptPairing(code: String) {
        require(code.length <= 16000) { "Pairing code too large" }
        val pending = get("pending") ?: error("Tap Pair with ChatGPT first")
        try {
            val blob = decode(code.trim())
            require(blob.size > 28) { "Invalid pairing code" }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(pending, "AES"), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            val plaintext = cipher.doFinal(blob.copyOfRange(12, blob.size))
            try {
                val data = JSONObject(plaintext.toString(Charsets.UTF_8))
                require(data.getInt("version") == 1)
                val id = data.getString("device_id")
                val token = data.getString("device_token")
                val site = data.getString("site_token")
                require(id.length in 16..80 && token.matches(Regex("[A-Za-z0-9_-]{43}")) && site.length in 16..8192)
                put("credentials", plaintext)
                prefs.edit().remove("pending").apply()
            } finally { plaintext.fill(0) }
        } finally { pending.fill(0) }
    }
    fun credentials(): DeviceCredentials? {
        val bytes = get("credentials") ?: return null
        try {
            val obj = JSONObject(bytes.toString(Charsets.UTF_8))
            return DeviceCredentials(obj.getString("device_id"), obj.getString("device_token"), obj.getString("site_token"))
        } finally { bytes.fill(0) }
    }
    fun saveApiKey(key: String) {
        val trimmed = key.trim()
        require(trimmed.startsWith("sk-") && trimmed.length in 20..512 && !trimmed.any { it.isWhitespace() }) { "Invalid key format" }
        val bytes = trimmed.toByteArray(Charsets.UTF_8)
        try { put("openai_key", bytes) } finally { bytes.fill(0) }
    }
    fun apiKey(): String? {
        val bytes = get("openai_key") ?: return null
        return try { bytes.toString(Charsets.UTF_8) } finally { bytes.fill(0) }
    }
    fun model(): String =
        if (prefs.getString("realtime_model", null) == MODEL_ECONOMY) MODEL_ECONOMY else MODEL_QUALITY
    fun saveModel(value: String) {
        require(value == MODEL_QUALITY || value == MODEL_ECONOMY)
        prefs.edit().putString("realtime_model", value).apply()
    }
    fun profile(): AssistantProfile = AssistantProfile(
        name = prefs.getString("assistant_name", null) ?: AssistantProfile().name,
        voice = prefs.getString("assistant_voice", null) ?: AssistantProfile().voice,
        style = prefs.getString("assistant_style", null) ?: AssistantProfile().style,
        opening = prefs.getString("assistant_intro_v2", null)
            ?: AssistantProfile.migrateOpening(prefs.getString("assistant_opening", null)),
        consentPrompt = prefs.getString("assistant_consent_prompt", null) ?: AssistantProfile.DEFAULT_CONSENT_PROMPT,
        askConsent = prefs.getBoolean("assistant_ask_consent", true),
        maxSeconds = prefs.getInt("assistant_max_seconds", CallPolicy.DEFAULT_SECONDS)
    ).normalized()
    fun saveProfile(profile: AssistantProfile) {
        val p = profile.normalized()
        prefs.edit().putString("assistant_name", p.name).putString("assistant_voice", p.voice)
            .putString("assistant_style", p.style).putString("assistant_intro_v2", p.opening)
            .putString("assistant_consent_prompt", p.consentPrompt)
            .putBoolean("assistant_ask_consent", p.askConsent)
            .putInt("assistant_max_seconds", p.maxSeconds).apply()
    }
    fun forgetApiKey() { prefs.edit().remove("openai_key").apply() }
    fun forget() { prefs.edit().remove("credentials").remove("pending").apply() }
}
