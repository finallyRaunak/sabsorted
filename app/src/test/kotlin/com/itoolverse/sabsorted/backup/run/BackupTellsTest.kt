package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.MOST_BODY_CHARS
import com.itoolverse.sabsorted.backup.MOST_CHOICE_CHARS
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

private const val FULL = "write failed: ENOSPC (No space left on device)"

/** What a run says of itself: nothing to back up, no room, what the file is without, a restore beside it. */
class BackupTellsTest {
    @get:Rule
    val world = BackupWorld()

    private fun failed(problem: BackupProblem) = RunEnd.Failed(problem)

    private fun status() =
        runBlocking {
            SwitchedBackups(
                world.runner,
                world.parts,
                QuickKeys(),
                world.phone,
                FakeScheduler(),
                kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined),
                Dispatchers.Unconfined,
                Dispatchers.Unconfined,
            ).status.first()
        }

    @Test
    fun `a phone with no message makes no backup and tells no one`() {
        world.messages(0)

        assertEquals(failed(BackupProblem.NOTHING_TO_BACK_UP), world.run(RunReason.WEEKLY))

        assertTrue(world.folder.files.isEmpty())
        assertTrue(world.records().isEmpty())
        assertTrue(world.alerts.problems.isEmpty())
        val status = status()
        assertEquals(BackupState.IDLE, status.state)
        assertEquals(BackupProblem.NOTHING_TO_BACK_UP, status.problem)
        assertNull(status.lastGoodAt)
        world.now += 30 * DAY
        assertNull(status().overdueSince)
    }

    @Test
    fun `an emptied phone replaces no backup, and the next messages are backed up as usual`() {
        world.messages(3)
        world.run()
        world.nextDay()
        val held =
            world.folder.files.keys
                .toList()
        world.messages(0)
        repeat(3) { assertEquals(failed(BackupProblem.NOTHING_TO_BACK_UP), world.nextDay(RunReason.WEEKLY)) }

        assertEquals(
            held,
            world.folder.files.keys
                .toList(),
        )
        assertEquals(world.records().last().verifiedAt, status().lastGoodAt)
        assertEquals(BackupProblem.NOTHING_TO_BACK_UP, status().problem)
        assertTrue(world.records().none { it.needsAnswer })
        assertNull(status().overdueSince)
        assertTrue(world.alerts.problems.isEmpty())

        world.messages(2)
        assertEquals(RunEnd.Done, world.nextDay(RunReason.WEEKLY))

        assertEquals(2, world.records().last().messageCount)
        assertNull(status().problem)
        assertTrue(
            world
                .records()
                .last()
                .needsAnswer
                .not(),
        )
    }

    @Test
    fun `an empty run holds the change it was made for`() {
        world.messages(0)
        var made = 0
        world.folder.step = { if (it == "before create") made++ }
        world.runner.changed()

        repeat(2) { runBlocking { world.runner.runForChange() } }

        assertEquals(1, made)
    }

    @Test
    fun `a good run leaves the word that a file was not confirmed, until the files are looked at again`() {
        world.notes.write(RunCounts(isFileUnconfirmed = true))

        world.run()

        assertTrue(status().isFileUnconfirmed)
    }

    @Test
    fun `messages the store never gives are not nothing to back up`() {
        world.messages(0)
        world.content.plainPart(1, 0)
        world.store.add(storedMms())
        world.reading.broken += MessageRef(MessageKind.MMS, 1)

        assertEquals(failed(BackupProblem.STORE_UNREADABLE), world.run())

        assertTrue(world.folder.files.isEmpty())
    }

    @Test
    fun `the counts are saved with the mark of a good file, and the page reads them there`() {
        world.content.plainPart(1, 0)
        world.store.add(storedMms())
        world.reading.broken += MessageRef(MessageKind.MMS, 1)
        world.run()
        // What is noted beside the record may be lost, or be of another file.
        world.notes.write(RunCounts())

        val record = world.records().single()
        assertEquals(listOf(0, 0), listOf(record.leftOutParts, record.notDownloaded))
        assertEquals(listOf(2, 1), listOf(record.notSaved, record.unreadable))
        val status = status()
        assertEquals(1, status.unreadable)
        assertEquals(2, status.notSaved)
    }

    @Test
    fun `texts too long to put back and choices left out are counted with the file`() {
        world.store.add(storedSms(id = 2, body = "x".repeat(MOST_BODY_CHARS + 1)))
        // One entry larger than all that a restore takes of them.
        val key = "h:" + "M".repeat(MOST_CHOICE_CHARS.toInt())
        world.write { db -> db.dao().upsertSenderRule(SenderRuleRow(key, SenderList.BLOCKED, 5, null, 4)) }

        assertEquals(RunEnd.Done, world.run())

        val record = world.records().single()
        assertEquals(listOf(1, 1), listOf(record.tooLong, record.choicesLeftOut))
        assertEquals(1, status().tooLong)
        assertEquals(1, status().choicesLeftOut)
    }

    @Test
    fun `a count that cannot be made is unknown, and never that of the file before`() {
        world.run()
        world.notSaved = null

        assertEquals(RunEnd.Done, world.nextDay())

        assertNull(world.records().last().notSaved)
        assertNull(status().notSaved)
        assertEquals(0, status().leftOutParts)
    }

    @Test
    fun `without a good backup the counts are unknown`() {
        world.folder.isThere = false
        world.run()

        assertNull(status().notSaved)
        assertNull(status().unreadable)
    }

    private fun fills(failure: () -> IOException) {
        world.folder.free = null
        world.folder.roomLeft = 100
        world.folder.full = failure
    }

    @Test
    fun `a picked folder that runs out of room says so, with the room unknown`() {
        fills { IOException(FULL) }

        assertEquals(failed(BackupProblem.LOW_STORAGE), world.run())

        assertEquals(OperationState.PAUSED, world.operation()?.state)
        assertNull(world.notes.counts.value.bytesFree)
        assertEquals(SPARE_BYTES, world.notes.counts.value.bytesNeeded)
        assertTrue(world.folder.files.isEmpty())
    }

    @Test
    fun `no room is told from the cause of a failure too, and a quota is no room`() {
        fills { IOException("made-up", IOException("EDQUOT (Quota exceeded)")) }

        assertEquals(failed(BackupProblem.LOW_STORAGE), world.run())
    }

    @Test
    fun `another failure where the room is unknown is a failed write`() {
        fills { IOException("made-up broken pipe") }

        assertEquals(failed(BackupProblem.WRITE_FAILED), world.run())
    }

    @Test
    fun `no room to set a picture aside is the phone's room, not that of the folder`() {
        world.folder.free = null
        world.store.add(storedMms(parts = listOf(world.content.filePart(1, 0, byteArrayOf(1, 2, 3)))))
        // A file where the folder for pictures is made.
        world.content.onOpen = { world.spool.apply { deleteRecursively() }.writeText("x") }

        assertEquals(failed(BackupProblem.LOW_WORKING_STORAGE), world.run(RunReason.WEEKLY))

        assertEquals(OperationState.PAUSED, world.operation()?.state)
        assertNull(world.notes.counts.value.bytesNeeded)
        assertNull(world.notes.counts.value.bytesFree)
        assertEquals(1, world.alerts.problems.size)
    }

    private fun restoreBegins() {
        var isBegun = false
        world.store.afterRead = {
            if (!isBegun) {
                isBegun = true
                world.restoreOf("made-up", "made-up", OperationState.RUNNING)
            }
        }
    }

    @Test
    fun `a restore that runs by the time the file is done ends the run, which is made again later`() {
        world.messages(3)
        restoreBegins()
        var isShown = false
        world.folder.step = { if (it == "before publish") isShown = true }

        assertEquals(failed(BackupProblem.RESTORE_RUNNING), world.run(RunReason.WEEKLY))

        assertTrue(!isShown)
        assertTrue(world.folder.files.isEmpty())
        assertTrue(world.records().isEmpty())
        assertEquals(OperationState.WAITING, world.operation()?.state)
        assertTrue(world.alerts.problems.isEmpty())
        world.restoreOf("made-up", "made-up", OperationState.PAUSED)
        assertEquals(RunEnd.Done, world.run(RunReason.WEEKLY))
    }

    @Test
    fun `a restore that begins as the file is shown leaves it unmarked and removed`() {
        world.run()
        world.folder.step = {
            if (it == "after publish") world.restoreOf("made-up", "made-up", OperationState.RUNNING)
        }

        assertEquals(failed(BackupProblem.RESTORE_RUNNING), world.nextDay())

        assertEquals(1, world.folder.files.size)
        assertEquals(1L, world.records().single().seq)
        assertEquals(1, world.read(world.newest()).count { it is BackupRecord.Sms })
    }
}
