package dev.phoneagent.shellruntime

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * ADB requires an exportable software RSA key for its authentication protocol.
 * Encrypt that key at rest with a non-exportable Android Keystore AES key.
 * Inspired by the Apache-2.0 Shizuku AdbKey design; no Shizuku manager API.
 */
internal class LocalAdbIdentity(context: Context, create: Boolean) : AbsAdbConnectionManager() {
    private val prefs = context.getSharedPreferences("local_adb_identity_v1", Context.MODE_PRIVATE)
    private val rsaKey: RSAPrivateCrtKey
    private val adbCertificate: Certificate

    init {
        val stored = prefs.getString("rsa_sealed", null)
        if (stored == null) {
            check(create) { "Pair the local device first" }
            rsaKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
                .generateKeyPair().private as RSAPrivateCrtKey
            val bytes = rsaKey.encoded
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(true))
                val sealed = cipher.iv + cipher.doFinal(bytes)
                check(prefs.edit().putString("rsa_sealed", Base64.encodeToString(sealed, Base64.NO_WRAP)).commit())
            } finally { bytes.fill(0) }
        } else {
            val sealed = Base64.decode(stored, Base64.DEFAULT)
            check(sealed.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(false), GCMParameterSpec(128, sealed.copyOfRange(0, 12)))
            val bytes = cipher.doFinal(sealed, 12, sealed.size - 12)
            try {
                rsaKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(bytes)) as RSAPrivateCrtKey
            } finally { bytes.fill(0); sealed.fill(0) }
        }
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(
            RSAPublicKeySpec(rsaKey.modulus, rsaKey.publicExponent))
        val subject = X500Name("CN=Phone Agent local ADB")
        val encoded = X509v3CertificateBuilder(subject, BigInteger.ONE, Date(0), Date(2524608000000L),
            Locale.ROOT, subject, SubjectPublicKeyInfo.getInstance(publicKey.encoded))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(rsaKey)).encoded
        adbCertificate = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(encoded))
        setApi(Build.VERSION.SDK_INT)
        setTimeout(10, TimeUnit.SECONDS)
        setThrowOnUnauthorised(true)
    }

    private fun encryptionKey(create: Boolean): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "ADB key unavailable" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    override fun getPrivateKey(): PrivateKey = rsaKey
    override fun getCertificate(): Certificate = adbCertificate
    override fun getDeviceName(): String = "PhoneAgent-local"

    companion object {
        private const val ALIAS = "phone_agent_local_adb_encryption"
        fun paired(context: Context): Boolean =
            context.getSharedPreferences("local_adb_identity_v1", Context.MODE_PRIVATE).getBoolean("paired", false)
        fun recordPaired(context: Context) = context.getSharedPreferences("local_adb_identity_v1", Context.MODE_PRIVATE)
            .edit().putBoolean("paired", true).commit()
    }
}
