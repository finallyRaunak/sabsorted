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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

private const val WEEK = 7 * DAY

/** Reading old files takes long. No week goes without a backup for it, and the files do not pile up for ever. */
class BackupPileTest {
    @get:Rule
    val world = BackupWorld()

    private fun good() = world.records().filter { it.verifiedAt != null }

    private fun twoBackups() {
        world.messages(4)
        repeat(2) { assertEquals(RunEnd.Done, world.nextDay()) }
    }

    // A weekly job whose time is up when it has read [reads] files to their end after the new one was shown.
    private fun week(reads: Int) {
        var isShown = false
        var done = 0
        world.folder.step = {
            if (it == "after publish") isShown = true
            val isOneMore = it == "end of file" || (reads == 0 && it == "before open")
            if (isShown && isOneMore && ++done > reads) throw CancellationException("made-up time")
        }
        world.now += WEEK
        runCatching { runBlocking { world.runner.run(RunReason.WEEKLY) { true } } }
        world.folder.step = {}
    }

    private fun assertMade(week: Int) {
        assertEquals("week $week", world.now, good().last().verifiedAt)
        assertEquals("week $week", OperationState.DONE, world.operation()?.state)
        assertTrue("week $week", world.told().isEmpty())
    }

    @Test
    fun `when no old file can be read in time, each week still has its backup`() {
        twoBackups()

        repeat(8) {
            week(reads = 0)
            assertMade(it)
        }

        assertEquals(10, good().size)
    }

    @Test
    fun `with time for one whole read a week, four files at most stay`() {
        twoBackups()

        repeat(12) {
            week(reads = 1)
            assertMade(it)
            assertTrue("week $it: ${good().size}", good().size <= 4)
        }
    }

    @Test
    fun `a run with time enough reads all again and keeps two`() {
        twoBackups()
        repeat(3) { week(reads = 1) }

        world.nextDay()

        assertEquals(2, good().size)
        assertEquals(2, world.folder.files.size)
        assertTrue(
            world.notes.counts.value.confirmed
                .isEmpty(),
        )
    }

    @Test
    fun `a file that was read in a cut run and is gone since holds the older ones`() {
        twoBackups()
        week(reads = 1)
        val oldest = good()[0].uri
        val kept = good().last().uri
        world.folder.step = { if (it == "after publish") world.folder.files.remove(kept) }

        world.nextDay()

        assertTrue(oldest in world.folder.files)
    }

    private fun fourFiles() {
        twoBackups()
        repeat(2) { week(reads = 0) }
        assertEquals(4, good().size)
    }

    @Test
    fun `short of room, the old files go before the backup is tried`() {
        fourFiles()
        world.folder.free = 1

        assertEquals(RunEnd.Failed(BackupProblem.LOW_STORAGE), world.run(RunReason.WEEKLY))

        assertEquals(2, world.folder.files.size)
    }

    @Test
    fun `after a folder of unknown room was full, the old files go first the next time`() {
        fourFiles()
        world.folder.free = null
        world.folder.full = { IOException("ENOSPC") }
        world.folder.roomLeft = 0
        assertEquals(RunEnd.Failed(BackupProblem.LOW_STORAGE), world.run(RunReason.WEEKLY))
        assertEquals(4, world.folder.files.size)

        assertEquals(RunEnd.Failed(BackupProblem.LOW_STORAGE), world.run(RunReason.WEEKLY))

        assertEquals(2, world.folder.files.size)
    }

    @Test
    fun `a job that wants no backup still tidies`() {
        fourFiles()
        runBlocking { world.settings.update { it.copy(weeklyBackup = false) } }

        assertEquals(RunEnd.NotWanted, world.run(RunReason.WEEKLY))

        assertEquals(2, world.folder.files.size)
    }

    @Test
    fun `with room, nothing old is read before the new file is written`() {
        fourFiles()
        var readBefore = 0
        var isWritten = false
        world.folder.step = {
            if (it == "before write") isWritten = true
            if (!isWritten && it == "before open") readBefore++
        }

        world.nextDay()

        assertEquals(0, readBefore)
        assertEquals(2, world.folder.files.size)
    }

    @Test
    fun `a clean-up at start gives way to a run that waits`() {
        fourFiles()
        var left = 0
        var job: Job? = null
        var isStarted = false
        world.folder.step = {
            if (it == "before open" && !isStarted) {
                isStarted = true
                job =
                    CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
                        world.runner.run(RunReason.WEEKLY)
                    }
            }
            if (it == "before create") left = world.folder.files.size
        }

        runBlocking {
            world.runner.cleanUp()
            job?.join()
        }

        assertEquals(4, left)
    }

    @Test
    fun `a tidying stops of itself before Android stops the job`() {
        twoBackups()
        world.folder.step = { if (it == "end of file") world.now += 9 * 60_000 }

        assertEquals(RunEnd.Done, world.nextDay(RunReason.WEEKLY))

        assertEquals(3, world.folder.files.size)
    }
}
