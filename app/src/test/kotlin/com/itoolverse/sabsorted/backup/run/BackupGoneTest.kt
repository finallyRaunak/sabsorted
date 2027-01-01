package com.itoolverse.sabsorted.backup.run

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** A backup the person deleted, or whose folder they deleted, is not shown as there. */
class BackupGoneTest {
    @get:Rule
    val world = BackupWorld()

    private fun status() =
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
            ).status.first()
        }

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

        assertEquals(older, status().lastGoodAt)
        assertEquals(listOf(1L), seqs())
    }

    @Test
    fun `with every file deleted there is no last good backup`() {
        twoBackups()
        world.folder.files.clear()

        assertNull(status().lastGoodAt)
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
}
