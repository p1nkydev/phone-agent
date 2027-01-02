package dev.phoneagent.data.personal

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.phoneagent.domain.personal.ContextKey
import dev.phoneagent.domain.personal.RecordRepository
import dev.phoneagent.domain.personal.RecordStoreException
import dev.phoneagent.domain.personal.RecordStoreFailure
import java.nio.file.Files
import java.security.KeyStore
import java.time.Clock
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Production factory: app-private no-backup folder and a separate, non-exportable Keystore key per context. */
object AndroidPersonalStores {
    fun <T> open(
        context: Context,
        key: ContextKey,
        codec: RecordCodec<T>,
        clock: Clock = Clock.systemUTC(),
    ): RecordRepository<T> {
        try {
            val directory = context.applicationContext.noBackupFilesDir.toPath().resolve("personal-records-v1")
            Files.createDirectories(directory)
            val secret = PersonalFileLocks.withLock(directory.resolve(".key-generation.lock")) {
                val alias = "phone_agent_personal_records_v1_" + key.value
                val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                val existing = store.getKey(alias, null)
                if (existing != null) {
                    existing as? SecretKey ?: throw RecordStoreException(RecordStoreFailure.UNAVAILABLE)
                } else {
                    // Never recreate a lost key over an existing snapshot.
                    if (Files.exists(directory.resolve(key.value + ".records"))) {
                        throw RecordStoreException(RecordStoreFailure.UNAVAILABLE)
                    }
                    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                    generator.init(KeyGenParameterSpec.Builder(alias,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .build())
                    generator.generateKey()
                }
            }
            return PersonalRecordStore(directory, key, codec, secret, clock)
        } catch (failure: RecordStoreException) {
            throw failure
        } catch (_: Exception) {
            throw RecordStoreException(RecordStoreFailure.UNAVAILABLE)
        }
    }
}
