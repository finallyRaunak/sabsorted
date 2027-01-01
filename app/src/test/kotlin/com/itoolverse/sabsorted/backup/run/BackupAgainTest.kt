package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.Argon2Settings
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.data.fake.Died
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A backup that was left unfinished, or that no longer is what is wanted, is made again. */
class BackupAgainTest {
    @get:Rule
    val world = BackupWorld()

    private val jobs = FakeScheduler()

    private fun backups() =
        SwitchedBackups(
            world.runner,
            world.parts,
            QuickKeys(),
            world.phone,
            jobs,
            kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined),
            Dispatchers.Unconfined,
            Dispatchers.Unconfined,
        )

    private fun atStart() = runBlocking { backups().atStart() }

    // The process ends while the file is written.
    private fun dies(reason: RunReason = RunReason.ASKED) {
        world.folder.step = {
            if (it == "before write" || world.driver.died) {
                world.driver.dieAt = 0
                throw Died()
            }
        }
        runCatching { world.run(reason) }
        world.folder.step = {}
        world.start()
    }

    private fun isOff() = runBlocking { world.settings.update { it.copy(weeklyBackup = false) } }

    private fun key(words: String) =
        Protection.Passphrase(
            QuickKeys().derive(words.toCharArray(), ByteArray(16) { words.length.toByte() }, Argon2Settings.DEFAULT),
            null,
        )

    @Test
    fun `a backup that a process left is made again once`() {
        world.messages(2)
        dies()

        atStart()

        assertEquals(1, jobs.scheduled)
        assertEquals(1, jobs.again)
        assertEquals(RunEnd.Done, world.run(RunReason.AGAIN))
        assertEquals(RunEnd.NotWanted, world.run(RunReason.AGAIN))
        atStart()
        assertEquals(1, jobs.again)
    }

    @Test
    fun `with the switch off what was left is not made again`() {
        world.messages(2)
        isOff()
        dies()
        atStart()

        assertEquals(RunEnd.NotWanted, world.run(RunReason.AGAIN))

        assertTrue(world.records().isEmpty())
    }

    @Test
    fun `a second end in a row waits for the daily check`() {
        dies()
        atStart()
        dies(RunReason.AGAIN)

        assertEquals(RunEnd.NotWanted, world.run(RunReason.AGAIN))
        atStart()

        assertEquals(1, jobs.again)
        assertEquals(RunEnd.Done, world.run(RunReason.OVERDUE))
        dies()
        atStart()
        assertEquals(2, jobs.again)
    }

    @Test
    fun `nothing left, nothing asked`() {
        world.run()

        atStart()

        assertEquals(1, jobs.scheduled)
        assertEquals(0, jobs.again)
    }

    @Test
    fun `due also when the last good file is not protected as backups now are`() {
        world.run()
        world.keyFile.write(key("made up words"))

        assertEquals(RunEnd.Done, world.nextDay(RunReason.OVERDUE))
        assertEquals(RunEnd.NotWanted, world.nextDay(RunReason.OVERDUE))
        world.keyFile.write(key("other made-up words"))
        assertEquals(RunEnd.Done, world.nextDay(RunReason.OVERDUE))
        world.keyFile.write(Protection.None)
        assertEquals(RunEnd.Done, world.nextDay(RunReason.OVERDUE))
    }

    @Test
    fun `due also when the folder in use holds no good file`() {
        world.run()
        assertEquals(RunEnd.NotWanted, world.nextDay(RunReason.OVERDUE))
        world.folder.files.clear()

        assertEquals(RunEnd.Done, world.nextDay(RunReason.OVERDUE))
    }

    @Test
    fun `not due with the switch off`() {
        world.run()
        isOff()
        world.folder.files.clear()

        assertEquals(RunEnd.NotWanted, world.nextDay(RunReason.OVERDUE))
    }

    @Test
    fun `one automatic try a day for the same reason`() {
        world.hasRole = false
        assertEquals(RunEnd.Failed(BackupProblem.NO_ROLE), world.run(RunReason.OVERDUE))

        assertEquals(RunEnd.NotWanted, world.run(RunReason.OVERDUE))

        assertEquals(RunEnd.Failed(BackupProblem.NO_ROLE), world.nextDay(RunReason.OVERDUE))
        world.hasRole = true
        assertEquals(RunEnd.Done, world.nextDay(RunReason.OVERDUE))
        world.folder.files.clear()
        // Another reason is another try.
        assertEquals(RunEnd.Done, world.run(RunReason.OVERDUE))
        world.folder.files.clear()
        assertEquals(RunEnd.NotWanted, world.run(RunReason.OVERDUE))
    }

    private fun cut(seq: Long) {
        val uri = checkNotNull(world.records().first { it.seq == seq }.uri)
        val file = world.folder.files.getValue(uri)
        file.bytes = file.bytes.copyOf(file.bytes.size - 20)
    }

    // Three good files, the oldest not removed yet as the process ended first.
    private fun threeGood() {
        world.run()
        world.nextDay()
        world.folder.step = {
            if (it == "before remove" || world.driver.died) {
                world.driver.dieAt = 0
                throw Died()
            }
        }
        runCatching { world.nextDay() }
        world.folder.step = {}
        world.start()
        assertEquals(3, world.folder.files.size)
    }

    @Test
    fun `nothing older goes while a file to be kept is shorter than it was`() {
        threeGood()
        cut(2)
        cut(3)

        runBlocking { world.runner.cleanUp() }

        assertEquals(3, world.folder.files.size)
        assertEquals(listOf(1L), world.records().map { it.seq })
    }

    @Test
    fun `of a record without a size the file is read through`() {
        threeGood()
        world.write { db ->
            db.backups().all().forEach { db.backups().update(it.copy(bytes = null, digest = null)) }
        }
        cut(3)

        runBlocking { world.runner.cleanUp() }

        assertEquals(3, world.folder.files.size)
        assertEquals(listOf(1L, 2L), world.records().map { it.seq })
        world.nextDay()
        assertEquals(listOf(2L, 4L), world.records().map { it.seq })
    }

    @Test
    fun `the size is kept with the record`() {
        world.run()

        val file =
            world.folder.files.values
                .single()
        assertEquals(
            file.bytes.size.toLong(),
            world.records().single().bytes,
        )
    }

    @Test
    fun `while the folder is away no record is forgotten`() {
        threeGood()
        world.folder.isThere = false

        runBlocking { world.runner.cleanUp() }

        assertEquals(3, world.records().size)
    }

    @Test
    fun `a file of another time is not this backup, though it is one`() {
        threeGood()
        val records = world.records()
        val older = world.folder.files.getValue(checkNotNull(records[0].uri))
        world.folder.files
            .getValue(checkNotNull(records[2].uri))
            .bytes = older.bytes
        world.write { db -> db.backups().update(records[2].copy(bytes = older.bytes.size.toLong())) }

        runBlocking { world.runner.cleanUp() }

        assertEquals(3, world.folder.files.size)
        assertFalse(world.records().any { it.seq == 3L })
    }
}
