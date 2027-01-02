package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A backup the person deleted, or whose folder they deleted, is not shown as there. */
class BackupGoneTest {
    @get:Rule
    val world = BackupWorld()

    private fun status(until: (BackupStatus) -> Boolean = { true }) =
        runBlocking {
            SwitchedBackups(
                world.runner,
                world.parts,
                QuickKeys(),
                world.phone,
                FakeScheduler(),
                CoroutineScope(Dispatchers.Unconfined),
                Dispatchers.Unconfined,
                Dispatchers.Unconfined,
            ).status.first(until)
        }

    // The look goes on beside the status, which shows what it knew first.
    private fun looked() = runBlocking { world.runner.lookForGone() }

    private fun seqs() = world.records().map { it.seq }

    private fun delete(seq: Long) = world.folder.files.remove(world.records().first { it.seq == seq }.uri)

    private fun twoBackups() {
        repeat(2) { assertEquals(RunEnd.Done, world.nextDay()) }
    }

    @Test
    fun `asked for, the status no longer shows a deleted file as the last good backup`() {
        twoBackups()
        val older = world.records().first().verifiedAt
        delete(2)

        assertEquals(older, status { it.lastGoodAt == older }.lastGoodAt)
        assertEquals(listOf(1L), seqs())
    }

    @Test
    fun `with every file deleted there is no last good backup`() {
        twoBackups()
        world.folder.files.clear()

        assertNull(status { it.lastGoodAt == null }.lastGoodAt)
        assertEquals(emptyList<Long>(), seqs())
    }

    @Test
    fun `after that a new backup is due, though an older one is recent and one was tried today`() {
        twoBackups()
        assertEquals(RunEnd.NotWanted, world.run(RunReason.OVERDUE))
        delete(2)
        status()

        assertEquals(RunEnd.Done, world.run(RunReason.OVERDUE))
        assertEquals(RunEnd.NotWanted, world.nextDay(RunReason.OVERDUE))
    }

    @Test
    fun `the daily check finds it by itself`() {
        twoBackups()
        delete(2)

        assertEquals(RunEnd.Done, world.nextDay(RunReason.OVERDUE))

        assertEquals(listOf(1L, 3L), seqs())
    }

    @Test
    fun `the weekly check finds it also with backup off`() {
        twoBackups()
        delete(2)
        runBlocking { world.settings.update { it.copy(weeklyBackup = false) } }

        assertEquals(RunEnd.NotWanted, world.nextDay(RunReason.WEEKLY))

        assertEquals(listOf(1L), seqs())
    }

    @Test
    fun `a folder that does not answer changes nothing`() {
        twoBackups()
        delete(2)
        val last = world.records().last().verifiedAt
        world.folder.isThere = false
        assertEquals(last, status().lastGoodAt)
        world.folder.isThere = true
        world.folder.denied = { SecurityException("made-up") }

        assertEquals(last, status().lastGoodAt)
        assertEquals(listOf(1L, 2L), seqs())
    }

    @Test
    fun `no file is read to tell`() {
        twoBackups()
        var reads = 0
        world.folder.step = { if (it == "before open") reads++ }

        status()

        assertEquals(0, reads)
    }

    @Test
    fun `one that a clean-up meets first makes a new backup due too`() {
        twoBackups()
        // Three good ones, as when the process ended before the oldest went.
        world.folder.step = {
            if (it == "before remove" || world.driver.died) {
                world.driver.dieAt = 0
                throw com.itoolverse.sabsorted.data.fake
                    .Died()
            }
        }
        runCatching { world.nextDay() }
        world.folder.step = {}
        world.start()
        delete(3)

        runBlocking { world.runner.cleanUp() }

        assertEquals(listOf(1L, 2L), seqs())
        assertEquals(RunEnd.Done, world.run(RunReason.OVERDUE))
    }

    private fun uri(seq: Long) = checkNotNull(world.records().first { it.seq == seq }.uri)

    @Test
    fun `a listing without a file that opens forgets nothing`() {
        twoBackups()
        world.folder.unlisted =
            world.folder.files.keys
                .toSet()

        looked()

        assertEquals(listOf(1L, 2L), seqs())
    }

    @Test
    fun `a file that is not listed and says nothing when opened is not known to be gone`() {
        twoBackups()
        world.folder.unlisted = setOf(uri(2))
        world.folder.silent = setOf(uri(2))

        looked()

        assertEquals(listOf(1L, 2L), seqs())
    }

    @Test
    fun `not found alone forgets nothing, at a look or before old files go`() {
        twoBackups()
        world.folder.notFound = setOf(uri(2))
        looked()
        assertEquals(listOf(1L, 2L), seqs())

        assertEquals(RunEnd.Done, world.nextDay())

        assertEquals(listOf(1L, 2L, 3L), seqs())
    }

    @Test
    fun `with the folder away no kept record goes`() {
        twoBackups()
        world.folder.step = {
            if (it == "after publish") world.folder.isThere = false
        }

        world.nextDay()

        assertEquals(listOf(1L, 2L, 3L), seqs())
    }

    @Test
    fun `the status is there while the folder has not answered`() {
        twoBackups()
        val last = world.records().last().verifiedAt
        delete(2)
        var asked = 0
        world.folder.step = { if (it == "before gone") asked++ }

        runBlocking {
            val hung = CoroutineScope(StandardTestDispatcher())
            val backups =
                SwitchedBackups(
                    world.runner,
                    world.parts,
                    QuickKeys(),
                    world.phone,
                    FakeScheduler(),
                    hung,
                    Dispatchers.Unconfined,
                    Dispatchers.Unconfined,
                )
            // Nothing runs what is launched in that scope.
            assertEquals(last, withTimeout(5_000) { backups.status.first() }.lastGoodAt)
        }
        assertEquals(0, asked)
    }

    @Test
    fun `the file that carries the question takes it and its alert with it`() {
        world.messages(10)
        twoBackups()
        world.messages(2)
        world.nextDay()
        assertTrue(world.records().last().needsAnswer)
        delete(3)

        looked()

        assertFalse(status().needsAnswer)
        assertTrue(world.told().isEmpty())
        assertTrue(ProblemKind.BACKUP_SMALLER in world.alerts.removed.map { (it as AlertKey.Problem).kind })
    }

    @Test
    fun `a file that cannot be opened for another reason is not gone`() {
        twoBackups()
        world.folder.unlisted = setOf(uri(2))
        world.folder.failing = setOf(uri(2))

        looked()

        assertEquals(listOf(1L, 2L), seqs())
    }
}
