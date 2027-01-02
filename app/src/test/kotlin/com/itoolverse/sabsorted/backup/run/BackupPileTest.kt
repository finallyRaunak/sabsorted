package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.restore.RestoreProblem
import com.itoolverse.sabsorted.data.fake.Died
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
    fun `with time for one whole read a week, two files stay`() {
        twoBackups()

        repeat(12) {
            week(reads = 1)
            assertMade(it)
            assertEquals("week $it", 2, good().size)
        }
    }

    @Test
    fun `one job that can read one file clears a pile of eight`() {
        twoBackups()
        repeat(6) { week(reads = 0) }
        assertEquals(8, good().size)

        week(reads = 1)

        assertEquals(2, good().size)
        assertEquals(2, world.folder.files.size)
    }

    // Header whole, the end missing.
    private fun cutShortAfterACutPass(): List<String?> {
        twoBackups()
        repeat(2) { week(reads = 0) }
        good().takeLast(2).forEach {
            val file = world.folder.files.getValue(checkNotNull(it.uri))
            file.bytes = file.bytes.copyOf(file.bytes.size - 20)
        }
        return good().dropLast(2).map { it.uri }
    }

    @Test
    fun `files cut short after a cut pass hold the older ones at the start of the app`() {
        val older = cutShortAfterACutPass()
        world.start()

        runBlocking { world.runner.cleanUp() }

        assertTrue(older.all { it in world.folder.files })
    }

    @Test
    fun `files cut short after a cut pass hold the older ones after a backup`() {
        val older = cutShortAfterACutPass()

        assertEquals(RunEnd.Done, world.nextDay(RunReason.WEEKLY))

        assertTrue(older.all { it in world.folder.files })
    }

    // Every whole read takes longer than a tidying before a backup may.
    private fun slowReads() {
        world.folder.step = { if (it == "before open") world.now += 4 * 60_000 }
    }

    @Test
    fun `short of room with slow files, the run still fails aloud`() {
        fourFiles()
        world.folder.free = 1
        slowReads()

        assertEquals(RunEnd.Failed(BackupProblem.LOW_STORAGE), world.run(RunReason.WEEKLY))

        assertEquals(1, world.alerts.problems.size)
        assertEquals(4, world.folder.files.size)
    }

    @Test
    fun `room that is back after it ran out, with slow files, gives a backup the same week`() {
        fourFiles()
        world.folder.free = 1
        world.run(RunReason.WEEKLY)
        world.folder.free = 10L * 1024 * 1024 * 1024
        slowReads()
        val before = checkNotNull(good().last().verifiedAt)

        assertEquals(RunEnd.Done, world.nextDay(RunReason.WEEKLY))

        assertTrue(checkNotNull(good().last().verifiedAt) > before)
    }

    @Test
    fun `an old file of another size is left`() {
        fourFiles()
        val (longer, plain) = good().map { checkNotNull(it.uri) }
        world.folder.files
            .getValue(longer)
            .let { it.bytes += 0 }

        week(reads = 9)

        assertTrue(longer in world.folder.files)
        assertTrue(plain !in world.folder.files)
        assertTrue(world.notes.counts.value.isFileUnconfirmed)
    }

    @Test
    fun `where the size is not told the header is enough`() {
        fourFiles()
        val longer = checkNotNull(good().first().uri)
        world.folder.files
            .getValue(longer)
            .let { it.bytes += 0 }
        world.folder.isSizeTold = false

        week(reads = 9)

        assertTrue(longer !in world.folder.files)
    }

    @Test
    fun `a new file whose size is told wrong keeps its record, and nothing older goes`() {
        twoBackups()
        world.folder.step = {
            if (it == "after publish") {
                world.folder.files.values
                    .last()
                    .let { file -> file.bytes += 0 }
            }
        }

        world.nextDay()

        assertEquals(3, good().size)
        assertEquals(3, world.folder.files.size)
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
    fun `a clean-up that ends a left backup does not tidy first`() {
        fourFiles()
        world.folder.step = {
            if (it == "before write" || world.driver.died) {
                world.driver.dieAt = 0
                throw Died()
            }
        }
        runCatching { world.nextDay() }
        world.folder.step = {}
        world.start()

        assertTrue(runBlocking { world.runner.cleanUp() })

        assertEquals(4, good().count { it.uri in world.folder.files })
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

    // How many files stay when the oldest of two was read by a finished restore that ended with [error].
    private fun keptAfterARestore(error: String?): Boolean {
        twoBackups()
        val read = world.records().first()
        world.restoreOf(checkNotNull(read.uri), "made-up", OperationState.DONE, error)

        repeat(3) { assertEquals(RunEnd.Done, world.nextDay(RunReason.WEEKLY)) }

        return read.uri in world.folder.files
    }

    @Test
    fun `the file whose settings are still to be saved is kept`() {
        assertTrue(keptAfterARestore(RestoreProblem.SETTINGS_NOT_SAVED.name))
        assertEquals("that one and the last two", 3, world.folder.files.size)
    }

    @Test
    fun `the file of a restore that is done is not kept`() {
        assertFalse(keptAfterARestore(error = null))
        assertEquals(2, world.folder.files.size)
    }

    @Test
    fun `a clock that is put back ends the tidying`() {
        twoBackups()
        world.folder.step = { if (it == "end of file") world.now -= 60 * 60_000 }

        assertEquals(RunEnd.Done, world.nextDay(RunReason.WEEKLY))

        assertEquals(3, world.folder.files.size)
    }

    @Test
    fun `a tidying stops of itself before Android stops the job`() {
        twoBackups()
        world.folder.step = { if (it == "end of file") world.now += 9 * 60_000 }

        assertEquals(RunEnd.Done, world.nextDay(RunReason.WEEKLY))

        assertEquals(3, world.folder.files.size)
    }
}
