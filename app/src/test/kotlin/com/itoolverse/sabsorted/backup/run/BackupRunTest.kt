package com.itoolverse.sabsorted.backup.run

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.BackupAlert
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BackupRunTest {
    @get:Rule
    val world = BackupWorld()

    private fun failed(problem: BackupProblem) = RunEnd.Failed(problem)

    private fun names() =
        world.folder.files.values
            .map { it.name }

    private fun problems() = world.alerts.problems.map { it.kind }

    @Test
    fun `a backup is read back, marked good and shown to others`() {
        world.messages(3)

        assertEquals(RunEnd.Done, world.run())

        val record = world.records().single()
        assertEquals(3, record.messageCount)
        assertEquals(START, record.verifiedAt)
        assertTrue(
            world.folder.files.values
                .single()
                .isPublished,
        )
        assertEquals("sabsorted-backup-2027-01-15-0800.ssbak", record.name)
        val file = world.read(world.newest())
        assertEquals(3, file.count { it is BackupRecord.Sms })
        assertTrue(file.first() is BackupRecord.Manifest)
        assertEquals(OperationState.DONE, world.operation()?.state)
        assertEquals(2, world.notes.counts.value.notSaved)
        assertTrue(world.notes.counts.value.lastBytes > 0)
    }

    @Test
    fun `the newest two stay by running number, whatever the clock said, and other files are left`() {
        world.folder.files["other"] = FakeFile("sabsorted-backup-2030-01-01-0000.ssbak", byteArrayOf(1))
        world.run()
        world.now -= 900 * DAY
        world.run()
        world.now += 5_000 * DAY
        world.run()

        assertEquals(listOf(2L, 3L), world.records().map { it.seq })
        assertEquals(3, world.folder.files.size)
        assertNotNull(world.folder.files["other"])
    }

    @Test
    fun `two in one minute get two names, and a name Android changes is recorded as it is`() {
        world.run()
        world.run()

        assertEquals(
            listOf("sabsorted-backup-2027-01-15-0800.ssbak", "sabsorted-backup-2027-01-15-0800-2.ssbak"),
            names(),
        )
        world.folder.step = {
            if (it == "before create") {
                world.folder.files["late"] = FakeFile("sabsorted-backup-2027-01-15-0800-3.ssbak")
            }
        }
        world.run()

        assertEquals("sabsorted-backup-2027-01-15-0800-3.ssbak (1)", world.records().last().name)
    }

    @Test
    fun `off means no run by itself, and asked still works`() {
        runBlocking { world.settings.update { it.copy(weeklyBackup = false) } }

        assertEquals(RunEnd.NotWanted, world.run(RunReason.WEEKLY))
        assertEquals(RunEnd.NotWanted, world.run(RunReason.OVERDUE))
        assertEquals(RunEnd.Done, world.run(RunReason.ASKED))
    }

    @Test
    fun `the daily look runs only when the last good one is over 10 days old or dated ahead`() {
        assertEquals(RunEnd.Done, world.run(RunReason.OVERDUE))
        world.now += 10 * DAY
        assertEquals(RunEnd.NotWanted, world.run(RunReason.OVERDUE))
        world.now += 1
        assertEquals(RunEnd.Done, world.run(RunReason.OVERDUE))
        world.now -= 30 * DAY
        assertEquals(RunEnd.Done, world.run(RunReason.OVERDUE))
    }

    @Test
    fun `without the role, the key or the folder nothing is made and the run waits`() {
        world.run()
        world.hasRole = false
        assertEquals(failed(BackupProblem.NO_ROLE), world.run())
        assertEquals(OperationState.PAUSED, world.operation()?.state)
        world.hasRole = true
        world.folder.isThere = false
        assertEquals(failed(BackupProblem.NO_FOLDER), world.run())
        assertEquals("NO_FOLDER", world.operation()?.errorCode)
        world.folder.isThere = true

        assertEquals(1, world.folder.files.size)
        assertEquals(RunEnd.Done, world.nextDay())
    }

    @Test
    fun `a key that cannot be read stops the run and never makes an open file`() {
        world.keyFile.isLost = true

        assertEquals(failed(BackupProblem.NO_KEY), world.run())
        assertTrue(world.folder.files.isEmpty())
    }

    @Test
    fun `each alert is made once until a backup is good, and none for one the person asked for`() {
        world.folder.isThere = false
        world.run(RunReason.ASKED)
        assertTrue(problems().isEmpty())

        world.run(RunReason.WEEKLY)
        world.run(RunReason.WEEKLY)
        assertEquals(listOf(ProblemKind.BACKUP_FAILED), problems())

        world.now += 14 * DAY
        world.run(RunReason.WEEKLY)
        world.run(RunReason.WEEKLY)
        assertEquals(listOf(ProblemKind.BACKUP_FAILED, ProblemKind.BACKUP_OLD), problems())

        world.folder.isThere = true
        assertEquals(RunEnd.Done, world.run(RunReason.WEEKLY))
        assertTrue(world.told().isEmpty())
        assertTrue(world.alerts.removed.isNotEmpty())
    }

    @Test
    fun `a store that answers nothing is not an empty phone`() {
        world.messages(5)
        world.run()
        world.store.failNext = 1

        assertEquals(failed(BackupProblem.STORE_UNREADABLE), world.run(RunReason.WEEKLY))

        assertEquals(1, world.folder.files.size)
        assertEquals(5, world.read(world.newest()).count { it is BackupRecord.Sms })
    }

    @Test
    fun `a much smaller backup keeps the older ones until the person answers, four files at most`() {
        world.messages(10)
        world.run()
        world.nextDay()
        world.messages(0)
        repeat(4) { world.nextDay() }

        assertEquals(listOf(1L, 2L, 5L, 6L), world.records().map { it.seq })
        assertEquals(listOf(5L), world.records().filter { it.needsAnswer }.map { it.seq })
        assertEquals(listOf(ProblemKind.BACKUP_SMALLER), problems())
        assertEquals(setOf(BackupAlert.SMALLER), world.told())
    }

    @Test
    fun `half is not a sharp drop, less than half is`() {
        world.messages(10)
        world.run()
        world.messages(5)
        world.nextDay()
        assertFalse(world.records().any { it.needsAnswer })
        world.messages(2)
        world.nextDay()
        assertTrue(world.records().last().needsAnswer)
    }

    @Test
    fun `answering keep takes the records of the older ones and leaves their files`() {
        dropped()

        runBlocking { world.runner.rotation.answer(keepOld = true) }

        assertEquals(listOf(3L, 4L), world.records().map { it.seq })
        assertEquals(4, world.folder.files.size)
        assertFalse(world.records().any { it.needsAnswer })
    }

    @Test
    fun `answering go on removes as usual`() {
        dropped()

        runBlocking { world.runner.rotation.answer(keepOld = false) }

        assertEquals(listOf(3L, 4L), world.records().map { it.seq })
        assertEquals(2, world.folder.files.size)
    }

    private fun dropped() {
        world.messages(10)
        world.run()
        world.nextDay()
        world.messages(0)
        world.nextDay()
        world.nextDay()
    }

    @Test
    fun `the file an unfinished restore reads is kept, by its address or by what it holds`() {
        world.run()
        val first = world.newest()
        restoreOf(first, "made-up", OperationState.PAUSED)
        world.nextDay()
        world.nextDay()
        assertNotNull(world.folder.files[first])

        val hash =
            BackupReader()
                .header(
                    world.folder.files
                        .getValue(first)
                        .bytes
                        .inputStream(),
                ).hash
        restoreOf("elsewhere", hash.joinToString("") { "%02x".format(it) }, OperationState.PAUSED)
        world.nextDay()
        assertNotNull(world.folder.files[first])

        restoreOf("elsewhere", "made-up", OperationState.DONE)
        world.nextDay()
        assertNull(world.folder.files[first])
    }

    private fun restoreOf(
        uri: String,
        hash: String,
        state: OperationState,
    ) = world.db { db ->
        db.useWriterConnection { connection ->
            val operation =
                "INSERT OR REPLACE INTO operation (id, type, state, created_at, updated_at, attempts) " +
                    "VALUES (9, 'RESTORE', '${state.name}', 0, 0, 0)"
            connection.usePrepared(operation) { it.step() }
            val restore =
                "INSERT OR REPLACE INTO restore_state (operation_id, source, file_uri, header_hash, " +
                    "with_settings, messages_only, added, skipped, blocked_senders) " +
                    "VALUES (9, 'BACKUP', '$uri', '$hash', 0, 0, 0, 0, 0)"
            connection.usePrepared(restore) { it.step() }
        }
    }

    @Test
    fun `a restore that is going on holds the backup off, and one that waits does not`() {
        restoreOf("made-up", "made-up", OperationState.RUNNING)
        assertEquals(failed(BackupProblem.RESTORE_RUNNING), world.run(RunReason.WEEKLY))
        assertTrue(problems().isEmpty())

        restoreOf("made-up", "made-up", OperationState.PAUSED)
        assertEquals(RunEnd.Done, world.run(RunReason.WEEKLY))
    }

    @Test
    fun `not enough room pauses, and says how much is needed and free`() {
        world.folder.free = 1_000

        assertEquals(failed(BackupProblem.LOW_STORAGE), world.run(RunReason.WEEKLY))

        assertEquals(OperationState.PAUSED, world.operation()?.state)
        assertEquals(1_000L, world.notes.counts.value.bytesFree)
        assertEquals(SPARE_BYTES, world.notes.counts.value.bytesNeeded)
        assertEquals(listOf(ProblemKind.BACKUP_PAUSED), problems())
    }

    @Test
    fun `a disk that fills up in the middle leaves only the older backup`() {
        world.messages(5)
        world.run()
        world.folder.step = { if (it == "after create") world.folder.free = 10 }
        world.folder.roomLeft = 100

        assertEquals(failed(BackupProblem.LOW_STORAGE), world.run())

        assertEquals(1, world.folder.files.size)
        assertEquals(1, world.records().size)
        assertEquals(5, world.read(world.newest()).count { it is BackupRecord.Sms })
    }

    @Test
    fun `a file changed between writing and reading it back is removed`() {
        world.messages(5)
        world.run()
        world.folder.step = { step ->
            if (step == "before open") {
                val last =
                    world.folder.files.values
                        .last()
                if (!last.isPublished) last.bytes = last.bytes.copyOf(last.bytes.size - 1)
            }
        }

        assertEquals(failed(BackupProblem.CHECK_FAILED), world.run())

        assertEquals(1, world.folder.files.size)
        assertEquals(1, world.records().size)
    }

    @Test
    fun `the role lost before the file is marked leaves only the older one`() {
        world.run()
        world.folder.step = { if (it == "after publish") world.hasRole = false }

        assertEquals(failed(BackupProblem.NO_ROLE), world.run())

        assertEquals(1, world.folder.files.size)
        assertEquals(1L, world.records().single().seq)
    }

    @Test
    fun `a job out of time says so, one cancelled for another reason just waits`() {
        world.run()
        world.store.onCall = { if (it == "read") throw CancellationException("made-up stop") }
        world.messages(3)

        assertThrows(CancellationException::class.java) {
            runBlocking { world.runner.run(RunReason.WEEKLY) { false } }
        }
        assertEquals(OperationState.WAITING, world.operation()?.state)
        assertTrue(problems().isEmpty())

        assertThrows(CancellationException::class.java) {
            runBlocking { world.runner.run(RunReason.WEEKLY) { true } }
        }
        assertEquals("OUT_OF_TIME", world.operation()?.errorCode)
        assertEquals(listOf(ProblemKind.BACKUP_FAILED), problems())
        assertEquals(1, world.folder.files.size)
    }

    @Test
    fun `the record of a file that is no longer ours goes, and the file stays`() {
        world.run()
        val first = world.newest()
        world.nextDay()
        val foreign =
            world.folder.files
                .getValue(world.newest())
                .bytes
        world.folder.files
            .getValue(first)
            .bytes = foreign
        world.nextDay()

        assertEquals(listOf(2L, 3L), world.records().map { it.seq })
        assertNotNull(world.folder.files[first])
    }

    @Test
    fun `never turned on means nothing is made, and no operation or alert`() {
        world.keyFile.isNeverOn = true

        assertEquals(RunEnd.NotWanted, world.run(RunReason.WEEKLY))
        assertEquals(RunEnd.NotWanted, world.run(RunReason.ASKED))

        assertNull(world.operation())
        assertTrue(world.folder.files.isEmpty())
    }

    @Test
    fun `a name changed as the file is published is the one recorded, so it rotates like any other`() {
        world.folder.renamedOnPublish = { "$it (1)" }
        world.run()
        assertTrue(
            world
                .records()
                .single()
                .name
                .endsWith(" (1)"),
        )

        world.nextDay()
        world.nextDay()

        assertEquals(2, world.folder.files.size)
    }

    private fun record(seq: Long) = world.records().first { it.seq == seq }

    private fun delete(seq: Long) = world.folder.files.remove(record(seq).uri)

    @Test
    fun `nothing older is removed when a file that was to be kept is gone`() {
        world.run()
        world.nextDay()
        delete(2)

        assertEquals(RunEnd.Done, world.nextDay())

        assertEquals(listOf(1L, 3L), world.records().map { it.seq })
        assertEquals(2, world.folder.files.size)
    }

    @Test
    fun `answering go on removes nothing older when the newer files are gone`() {
        dropped()
        delete(3)
        delete(4)

        runBlocking { world.runner.rotation.answer(keepOld = false) }

        assertEquals(listOf(1L, 2L), world.records().map { it.seq })
        assertEquals(2, world.folder.files.size)
    }

    @Test
    fun `a kept file of another time, or that is no backup, is not counted as there`() {
        world.run()
        world.nextDay()
        world.folder.files
            .getValue(checkNotNull(record(2).uri))
            .bytes = byteArrayOf(1, 2, 3)

        world.nextDay()

        assertEquals(listOf(1L, 3L), world.records().map { it.seq })
        assertEquals(3, world.folder.files.size)
    }

    @Test
    fun `while a file cannot be looked at, its record stays and nothing is removed`() {
        dropped()
        world.folder.denied = { SecurityException("made-up") }

        runBlocking { world.runner.rotation.answer(keepOld = false) }

        assertEquals(listOf(1L, 2L, 3L, 4L), world.records().map { it.seq })
        assertEquals(4, world.folder.files.size)
    }

    @Test
    fun `without the role nothing is told, however long`() {
        world.run()
        world.hasRole = false
        world.now += 30 * DAY

        world.run(RunReason.WEEKLY)

        assertTrue(problems().isEmpty())
    }

    @Test
    fun `a pause and a failure are each told`() {
        world.folder.free = 1
        world.run(RunReason.WEEKLY)
        world.folder.free = null
        world.folder.isThere = false
        world.run(RunReason.WEEKLY)

        assertEquals(listOf(ProblemKind.BACKUP_PAUSED, ProblemKind.BACKUP_FAILED), problems())
        assertEquals(setOf(BackupAlert.PAUSED, BackupAlert.FAILED), world.told())
        world.folder.isThere = true
        world.run(RunReason.WEEKLY)
        assertTrue(world.told().isEmpty())
    }

    @Test
    fun `a failure after the file was found good does not undo the backup`() {
        world.notSaved = null

        assertEquals(RunEnd.Done, world.run(RunReason.WEEKLY))

        assertTrue(problems().isEmpty())
        assertEquals(OperationState.DONE, world.operation()?.state)
        assertEquals(1, world.folder.files.size)
    }

    private fun pictures(count: Int) =
        repeat(count) {
            world.content.plainPart(it + 1L, 0)
            world.store.add(storedMms(id = it + 1L))
        }

    @Test
    fun `a sharp drop is seen also when messages were left out`() {
        pictures(10)
        world.run()
        (1L..6L).forEach { world.reading.broken += MessageRef(MessageKind.MMS, it) }

        world.nextDay()

        assertTrue(world.records().last().needsAnswer)
        assertEquals(6, world.notes.counts.value.unreadable)
    }
}
