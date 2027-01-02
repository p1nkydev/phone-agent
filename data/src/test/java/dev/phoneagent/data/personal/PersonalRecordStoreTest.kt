package dev.phoneagent.data.personal

import dev.phoneagent.domain.personal.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec

class PersonalRecordStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private val context = ContextKey("fixture")
    private val key = SecretKeySpec(ByteArray(32) { 13 }, "AES")
    private val clock = Clock.fixed(Instant.parse("2027-01-02T12:00:00Z"), ZoneOffset.UTC)

    private class TextCodec(override val version: Int = 1, private val failLegacy: Boolean = false) : RecordCodec<String> {
        override fun encode(value: String): ByteArray {
            require(value.isNotBlank())
            return (if (version == 1) value else "v2:" + value).toByteArray()
        }
        override fun decode(version: Int, payload: ByteArray): String {
            val text = payload.toString(Charsets.UTF_8)
            return when (version) {
                1 -> text.also { require(!failLegacy) }
                2 -> text.also { require(it.startsWith("v2:")) }.removePrefix("v2:")
                else -> error("unsupported")
            }
        }
        override fun canonicalIdentity(value: String): ByteArray {
            require(value.isNotBlank())
            return value.toByteArray()
        }
    }

    private fun repo(codec: TextCodec = TextCodec(), scope: ContextKey = context, testClock: Clock = clock) =
        PersonalRecordStore(temp.root.toPath(), scope, codec, key, testClock)

    private fun draft(text: String = "synthetic_fixture_value", sourceId: String? = null) = RecordDraft(
        text, RecordTime(Instant.parse("2026-10-25T00:30:00Z"), ZoneId.of("Europe/Kyiv")),
        RecordSource(RecordSourceKind.IMPORT, sourceId?.let(::ExternalSourceId)),
        RecordPrecision.ESTIMATED, setOf(RecordReference(ContextKey("linked"), RecordId("other"))),
    )

    private val id = RecordId("fixture_id")
    private fun command(value: String) = CommandId(value)

    @Test fun createUpdateDeleteAndReplaySurviveNewRepositoryInstances() {
        val first = draft(sourceId = "source_1")
        assertEquals(MutationResult.Committed(id, 1, false), repo().create(command("create"), id, first))
        val saved = repo().get(id)!!
        assertEquals(first, saved.draft)
        assertEquals(clock.instant(), saved.createdAt)
        assertEquals(saved.createdAt, saved.updatedAt)
        assertEquals(1L, saved.revision)
        assertEquals(MutationResult.Committed(id, 1, true), repo().create(command("create"), id, first))
        assertEquals(MutationResult.CommandConflict, repo().create(command("create"), id, draft("different")))
        assertEquals(MutationResult.IdAlreadyExists, repo().create(command("new"), id, first))
        val later = Clock.fixed(clock.instant().plusSeconds(60), ZoneOffset.UTC)
        val next = first.copy(value = "updated", precision = RecordPrecision.EXACT)
        assertEquals(MutationResult.Committed(id, 2, false), repo(testClock = later).update(command("update"), id, 1, next))
        assertEquals(MutationResult.RevisionConflict(2), repo().update(command("stale"), id, 1, first))
        val updated = repo().get(id)!!
        assertEquals(saved.createdAt, updated.createdAt)
        assertEquals(later.instant(), updated.updatedAt)
        assertEquals(next, updated.draft)
        assertEquals(MutationResult.Committed(id, 3, false), repo().delete(command("delete"), id, 2))
        assertNull(repo().get(id))
        assertEquals(MutationResult.Committed(id, 3, true), repo().delete(command("delete"), id, 2))
        assertEquals(MutationResult.Committed(id, 2, true), repo().update(command("update"), id, 1, next))
        assertEquals(MutationResult.IdAlreadyExists, repo().create(command("resurrect"), id, first))
        assertEquals(MutationResult.NotFound, repo().delete(command("missing"), id, 3))
        assertEquals(MutationResult.InvalidPayload, repo().delete(command("bad_revision"), id, 0))
    }

    @Test fun sourceDedupeAndStablePaginationAreScopedAndDurable() {
        val r = repo()
        assertTrue(r.create(command("c1"), RecordId("a"), draft(sourceId = "same")) is MutationResult.Committed)
        assertEquals(MutationResult.DuplicateSource,
            repo().create(command("c2"), RecordId("b"), draft(sourceId = "same")))
        assertEquals(RecordId("a"), repo().getBySource(draft(sourceId = "same").source)?.id)
        assertNull(repo().getBySource(draft().source))
        assertTrue(r.create(command("c3"), RecordId("c"), draft(sourceId = "unique")) is MutationResult.Committed)
        assertEquals(MutationResult.DuplicateSource,
            repo().update(command("change_source"), RecordId("c"), 1, draft(sourceId = "same")))
        val p1 = repo().page(limit = 1)
        assertEquals(listOf(RecordId("a")), p1.records.map { it.id })
        assertEquals(RecordId("a"), p1.nextAfter)
        val p2 = repo().page(after = p1.nextAfter, limit = 1)
        assertEquals(listOf(RecordId("c")), p2.records.map { it.id })
        assertNull(p2.nextAfter)
        assertThrows(IllegalArgumentException::class.java) { repo().page(limit = 201) }
        val other = repo(scope = ContextKey("other"))
        assertTrue(other.create(command("c1"), RecordId("a"), draft(sourceId = "same")) is MutationResult.Committed)
        repo().erase()
        assertTrue(repo().page().records.isEmpty())
        assertNotNull(other.get(RecordId("a")))
    }

    @Test fun concurrentUpdatesHaveOneWinnerAndDistinctWritesAreDurable() {
        repo().create(command("seed"), id, draft())
        val pool = Executors.newFixedThreadPool(2)
        try {
            val ready = CountDownLatch(2)
            val start = CountDownLatch(1)
            val jobs = listOf("a", "b").map { value ->
                pool.submit<MutationResult> {
                    val instance = repo()
                    ready.countDown()
                    check(start.await(5, TimeUnit.SECONDS))
                    instance.update(command("update_$value"), id, 1, draft(value))
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            val results = jobs.map { it.get(5, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it is MutationResult.Committed })
            assertEquals(1, results.count { it == MutationResult.RevisionConflict(2) })
            assertEquals(2L, repo().get(id)!!.revision)
            val writes = (1..4).map { i -> pool.submit<MutationResult> {
                repo().create(command("different_$i"), RecordId("record_$i"), draft("fixture_$i"))
            } }
            assertTrue(writes.all { it.get(5, TimeUnit.SECONDS) is MutationResult.Committed })
            assertEquals(5, repo().page().records.size)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun migrationPreservesRecordsAndReceiptsAndRejectsDowngrades() {
        val initial = draft()
        repo().create(command("create"), id, initial)
        val before = repo().get(id)
        val next = repo(TextCodec(2))
        assertEquals(before, next.get(id))
        assertEquals(1, next.migrate())
        assertEquals(0, repo(TextCodec(2)).migrate())
        assertEquals(before, repo(TextCodec(2)).get(id))
        assertEquals(MutationResult.Committed(id, 1, true), repo(TextCodec(2)).create(command("create"), id, initial))
        assertEquals(RecordStoreFailure.UNSUPPORTED_SCHEMA, assertThrows(RecordStoreException::class.java) {
            repo().update(command("old"), id, 1, draft("downgrade"))
        }.failure)
        assertEquals(before, next.get(id))
    }

    @Test fun failedMigrationOrCorruptCiphertextNeverResetsStorage() {
        repo().create(command("create"), id, draft())
        val path = temp.root.toPath().resolve(context.value + ".records")
        val original = Files.readAllBytes(path)
        assertFalse(original.toString(Charsets.ISO_8859_1).contains("synthetic_fixture_value"))
        assertEquals(RecordStoreFailure.CORRUPT, assertThrows(RecordStoreException::class.java) {
            repo(TextCodec(2, failLegacy = true)).migrate()
        }.failure)
        assertArrayEquals(original, Files.readAllBytes(path))
        val corrupt = original.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        Files.write(path, corrupt)
        assertEquals(RecordStoreFailure.CORRUPT, assertThrows(RecordStoreException::class.java) { repo().page() }.failure)
        assertThrows(RecordStoreException::class.java) { repo().create(command("new"), RecordId("new"), draft()) }
        assertArrayEquals(corrupt, Files.readAllBytes(path))
    }

    @Test fun ciphertextCannotBeReadWithWrongContextOrKey() {
        repo().create(command("create"), id, draft())
        val path = temp.root.toPath().resolve(context.value + ".records")
        val encrypted = Files.readAllBytes(path)
        val wrongKeyRepo = PersonalRecordStore(temp.root.toPath(), context, TextCodec(),
            SecretKeySpec(ByteArray(32) { 14 }, "AES"), clock)
        assertEquals(RecordStoreFailure.CORRUPT, assertThrows(RecordStoreException::class.java) {
            wrongKeyRepo.get(id)
        }.failure)
        val anotherContext = ContextKey("another")
        Files.write(temp.root.toPath().resolve(anotherContext.value + ".records"), encrypted)
        assertEquals(RecordStoreFailure.CORRUPT, assertThrows(RecordStoreException::class.java) {
            repo(scope = anotherContext).get(id)
        }.failure)
        assertArrayEquals(encrypted, Files.readAllBytes(path))
    }

    @Test fun invalidPayloadsNeverChangePersistedState() {
        assertEquals(MutationResult.InvalidPayload, repo().create(command("blank"), id, draft(" ")))
        assertEquals(MutationResult.InvalidPayload,
            repo().create(command("oversize"), id, draft("a".repeat(MAX_PAYLOAD_BYTES + 1))))
        assertNull(repo().get(id))
        assertTrue(repo().page().records.isEmpty())
    }
}
