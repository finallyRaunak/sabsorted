package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.security.MessageDigest

/** Before an older backup goes, the ones to be kept and the one to go are known to be what was made. */
class BackupKeptTest {
    @get:Rule
    val world = BackupWorld()

    private fun uri(seq: Long) = checkNotNull(world.records().first { it.seq == seq }.uri)

    private fun file(uri: String) = world.folder.files.getValue(uri)

    private fun change(uri: String) {
        val bytes = file(uri).bytes
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
    }

    private fun twoBackups() {
        world.messages(4)
        repeat(2) { assertEquals(RunEnd.Done, world.nextDay()) }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun seqs() = world.records().map { it.seq }

    // Told once the new file is shown, which is after it was read back and before anything older goes.
    private fun afterPublish(work: () -> Unit) {
        world.folder.step = {
            if (it == "after publish") {
                world.folder.step = {}
                work()
            }
        }
    }

    // The [number]th file opened once the new one is shown: the two to be kept first, then the one to go.
    private fun atRead(
        number: Int,
        work: () -> Unit,
    ) = afterPublish {
        var reads = 0
        world.folder.step = { if (it == "before open" && ++reads == number) work() }
    }

    @Test
    fun `the digest of a file is kept as it was read back`() {
        world.run()

        val record = world.records().single()
        assertEquals(sha256(file(uri(1)).bytes), record.digest)
    }

    @Test
    fun `another document at the place of an old backup is left, and its record goes`() {
        twoBackups()
        val oldest = uri(1)
        file(oldest).bytes = "unrelated made-up document".toByteArray()

        assertEquals(RunEnd.Done, world.nextDay())

        assertNotNull(world.folder.files[oldest])
        assertEquals(listOf(2L, 3L), seqs())
    }

    @Test
    fun `another backup of the same length at an old address is left`() {
        twoBackups()
        val oldest = uri(1)
        // Its header, made as long as the file it takes the place of: only the time in it differs.
        file(oldest).bytes = file(uri(2)).bytes.copyOf(file(oldest).bytes.size)

        assertEquals(RunEnd.Done, world.nextDay())

        assertNotNull(world.folder.files[oldest])
    }

    @Test
    fun `an old file with the same header and length goes without being read through`() {
        twoBackups()
        val oldest = uri(1)
        change(oldest)

        assertEquals(RunEnd.Done, world.nextDay())

        assertNull(world.folder.files[oldest])
    }

    @Test
    fun `nothing older goes when both files to be kept changed without changing length`() {
        twoBackups()
        val oldest = uri(1)
        val second = uri(2)
        afterPublish {
            world.folder.files.keys
                .drop(1)
                .forEach(::change)
        }

        assertEquals(RunEnd.Done, world.nextDay())

        assertNotNull(world.folder.files[oldest])
        assertNotNull(world.folder.files[second])
        // The new one was read back a moment ago, and is not read again.
        assertEquals(listOf(1L, 3L), seqs())
        world.read(oldest)
        assertTrue(world.notes.counts.value.isFileUnconfirmed)
    }

    @Test
    fun `nothing older goes when one file to be kept changed`() {
        twoBackups()
        val oldest = uri(1)
        val second = uri(2)
        afterPublish { change(second) }

        assertEquals(RunEnd.Done, world.nextDay())

        assertEquals(3, world.folder.files.size)
        assertEquals(listOf(1L, 3L), seqs())
        assertNotNull(world.folder.files[oldest])
    }

    @Test
    fun `while the files cannot be read all stay, the backup is good, and the next run goes on`() {
        twoBackups()
        afterPublish { world.folder.denied = { SecurityException("made-up") } }

        assertEquals(RunEnd.Done, world.nextDay())

        assertEquals(listOf(1L, 2L, 3L), seqs())
        assertTrue(world.notes.counts.value.isFileUnconfirmed)
        assertEquals(OperationState.DONE, world.operation()?.state)
        world.folder.denied = null

        assertEquals(RunEnd.Done, world.nextDay())

        assertEquals(listOf(3L, 4L), seqs())
        assertFalse(world.notes.counts.value.isFileUnconfirmed)
    }

    @Test
    fun `an old file that cannot be read for a moment stays with its record`() {
        twoBackups()
        atRead(3) { world.folder.denied = { SecurityException("made-up") } }

        assertEquals(RunEnd.Done, world.nextDay())

        assertEquals(listOf(1L, 2L, 3L), seqs())
        assertEquals(3, world.folder.files.size)
        assertTrue(world.notes.counts.value.isFileUnconfirmed)
    }

    @Test
    fun `the record of an old file that is gone goes`() {
        twoBackups()
        world.folder.files.remove(uri(1))

        world.nextDay()

        assertEquals(listOf(2L, 3L), seqs())
        assertFalse(world.notes.counts.value.isFileUnconfirmed)
    }

    @Test
    fun `an old record without a digest is removed by its header and length`() {
        twoBackups()
        world.write { db -> db.backups().all().forEach { db.backups().update(it.copy(digest = null)) } }
        val oldest = uri(1)

        world.nextDay()

        assertNull(world.folder.files[oldest])
        assertEquals(listOf(2L, 3L), seqs())
    }

    @Test
    fun `an old record without a digest and with another length is left`() {
        twoBackups()
        val oldest = uri(1)
        world.write { db -> db.backups().all().forEach { db.backups().update(it.copy(digest = null)) } }
        file(oldest).bytes = file(oldest).bytes.copyOf(file(oldest).bytes.size - 1)

        world.nextDay()

        assertNotNull(world.folder.files[oldest])
        assertEquals(listOf(2L, 3L), seqs())
    }

    @Test
    fun `a restore that begins while the files are read keeps the one it reads`() {
        twoBackups()
        val oldest = uri(1)
        atRead(3) { world.restoreOf(oldest, "made-up", OperationState.RUNNING) }

        world.nextDay()

        assertNotNull(world.folder.files[oldest])
        assertEquals(listOf(1L, 2L, 3L), seqs())
    }

    @Test
    fun `work that stops backups does not wait for the old files to be read`() {
        twoBackups()
        var during = -1
        var stopper: Job? = null
        atRead(1) {
            stopper =
                CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
                    world.runner.stopFor { during = world.folder.files.size }
                }
        }

        assertEquals(RunEnd.Done, world.nextDay())
        runBlocking { checkNotNull(stopper).join() }

        assertEquals(3, during)
        assertFalse(world.notes.counts.value.isFileUnconfirmed)
    }

    @Test
    fun `a job out of time while the old files are read leaves the backup good`() {
        twoBackups()
        atRead(1) { throw CancellationException("made-up stop") }
        world.now += DAY

        assertThrows(CancellationException::class.java) {
            runBlocking { world.runner.run(RunReason.WEEKLY) { true } }
        }

        assertEquals(OperationState.DONE, world.operation()?.state)
        assertTrue(world.alerts.problems.isEmpty())
        assertEquals(3, world.records().count { it.verifiedAt != null })
    }
}
