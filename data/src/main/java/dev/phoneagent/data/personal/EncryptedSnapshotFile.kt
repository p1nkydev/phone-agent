package dev.phoneagent.data.personal

import dev.phoneagent.domain.personal.ContextKey
import dev.phoneagent.domain.personal.RecordStoreException
import dev.phoneagent.domain.personal.RecordStoreFailure
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Process-wide mutex + file lock: fresh snapshot read and atomic commit under one lease. */
internal object PersonalFileLocks {
    private val locks = ConcurrentHashMap<Path, Any>()

    fun <R> withLock(path: Path, action: () -> R): R {
        val canonical = path.toAbsolutePath().normalize()
        return synchronized(locks.computeIfAbsent(canonical) { Any() }) {
            Files.createDirectories(canonical.parent)
            FileChannel.open(canonical, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                channel.lock().use { action() }
            }
        }
    }
}

/**
 * Only authenticated ciphertext is written to disk. File replacement is atomic or rejected;
 * if the filesystem cannot atomically replace the snapshot, the old state is left intact.
 */
internal class EncryptedSnapshotFile(
    private val path: Path,
    private val context: ContextKey,
    private val secretKey: SecretKey,
) {
    companion object {
        private val HEADER = byteArrayOf(0x50, 0x41, 0x45, 0x01) // PAE1
        private const val NONCE_BYTES = 12
        private const val TAG_BYTES = 16
    }

    private val aad = ("personal-agent-records/1/" + context.value).toByteArray(Charsets.UTF_8)
    private val lockPath = path.resolveSibling(path.fileName.toString() + ".lock")

    fun <R> locked(action: () -> R): R = try {
        PersonalFileLocks.withLock(lockPath, action)
    } catch (failure: RecordStoreException) {
        throw failure
    } catch (_: Exception) {
        throw RecordStoreException(RecordStoreFailure.UNAVAILABLE)
    }

    fun load(): Snapshot {
        val size = try { Files.size(path) } catch (_: NoSuchFileException) { return Snapshot() }
        if (size !in (HEADER.size + NONCE_BYTES + TAG_BYTES).toLong()..
            (MAX_SNAPSHOT_BYTES + HEADER.size + NONCE_BYTES + TAG_BYTES).toLong()) {
            throw RecordStoreException(RecordStoreFailure.CORRUPT)
        }
        val packed = Files.readAllBytes(path)
        val plain = try {
            require(packed.copyOfRange(0, HEADER.size).contentEquals(HEADER))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey,
                GCMParameterSpec(128, packed.copyOfRange(HEADER.size, HEADER.size + NONCE_BYTES)))
            cipher.updateAAD(aad)
            cipher.doFinal(packed, HEADER.size + NONCE_BYTES, packed.size - HEADER.size - NONCE_BYTES)
        } catch (_: Exception) {
            throw RecordStoreException(RecordStoreFailure.CORRUPT)
        }
        return try {
            SnapshotFormat.decode(plain)
        } catch (failure: RecordStoreException) {
            throw failure
        } catch (_: Exception) {
            throw RecordStoreException(RecordStoreFailure.CORRUPT)
        } finally {
            plain.fill(0)
        }
    }

    fun save(snapshot: Snapshot) {
        val plain = SnapshotFormat.encode(snapshot)
        val packed = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            cipher.updateAAD(aad)
            val nonce = cipher.iv
            require(nonce.size == NONCE_BYTES)
            HEADER + nonce + cipher.doFinal(plain)
        } finally {
            plain.fill(0)
        }
        val temporary = Files.createTempFile(path.parent, "." + context.value + "-", ".tmp")
        try {
            FileOutputStream(temporary.toFile()).use { stream ->
                stream.write(packed)
                stream.fd.sync()
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            // Best effort directory fsync; some Android/filesystem providers reject directory channels.
            runCatching { FileChannel.open(path.parent, StandardOpenOption.READ).use { it.force(true) } }
        } finally {
            runCatching { Files.deleteIfExists(temporary) }
        }
    }

    fun erase() {
        Files.deleteIfExists(path)
        // Interrupted writes can leave authenticated ciphertext temporary files. Remove only this
        // context's scratch, under the same lock; never touch another context or a legacy store.
        Files.newDirectoryStream(path.parent, "." + context.value + "-*.tmp").use { stream ->
            stream.forEach { Files.deleteIfExists(it) }
        }
    }
}
