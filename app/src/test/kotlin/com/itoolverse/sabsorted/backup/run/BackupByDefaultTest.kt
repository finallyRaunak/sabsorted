package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.KeyState
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.data.settings.BackupAlert
import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.concurrent.thread

/** Backup turns itself on once, on a phone that never had it and never switched it off. */
class BackupByDefaultTest {
    @get:Rule
    val world = BackupWorld()

    private val jobs = FakeScheduler()
    private val app = CoroutineScope(Job() + Dispatchers.Unconfined)

    // Before the databases are closed. A wait for the import that never ends is ended here.
    @After
    fun ended() = runBlocking { app.coroutineContext.job.cancelAndJoin() }

    private val backups by lazy { switched() }

    private fun switched() =
        SwitchedBackups(
            world.runner,
            world.parts,
            QuickKeys(),
            world.phone,
            jobs,
            app,
            Dispatchers.Unconfined,
            Dispatchers.Unconfined,
        )

    // A start, and what it set going. A wait for the import is left waiting.
    private suspend fun start() {
        backups.atStart()
        settle()
    }

    private suspend fun settle() {
        withTimeoutOrNull(1_000) {
            app.coroutineContext.job.children
                .forEach { it.join() }
        }
    }

    private fun status() = runBlocking { backups.status.first() }

    private fun files() = world.folder.files.size

    private fun neverOn(imported: Boolean = true) {
        world.keyFile.isNeverOn = true
        if (imported) world.finishImport()
    }

    private fun assertNeverOn() {
        assertEquals(KeyState.NEVER_ON, world.keyFile.state())
        assertEquals(0, files())
    }

    @Test
    fun `a start turns backup on without a passphrase, schedules the jobs and makes a backup`() =
        runBlocking {
            neverOn()
            assertEquals(BackupState.OFF, status().state)
            assertFalse(status().isOn)

            start()

            assertEquals(KeyState.OPEN, world.keyFile.state())
            assertEquals(1, jobs.scheduled)
            assertEquals(1, files())
            val status = status()
            assertTrue(status.isOn)
            assertEquals(BackupState.IDLE, status.state)
            assertEquals(START, status.lastGoodAt)
            assertEquals(false, status.lastGoodProtected)
        }

    @Test
    fun `a status that is watched hears of it`() =
        runBlocking {
            neverOn(imported = false)
            val seen = async(Dispatchers.Unconfined) { backups.status.first { it.isOn } }
            start()
            world.finishImport()

            assertEquals(KeyState.OPEN, withTimeout(5_000) { seen.await() }.key)
        }

    @Test
    fun `nothing is turned on until the first import has finished, and then it is`() =
        runBlocking {
            neverOn(imported = false)

            start()
            assertNeverOn()

            world.finishImport()
            withTimeout(5_000) { backups.status.first { it.lastGoodAt != null } }
            assertEquals(KeyState.OPEN, world.keyFile.state())
        }

    @Test
    fun `without the SMS role nothing is turned on, and a later start with it does`() =
        runBlocking {
            neverOn()
            world.hasRole = false

            start()
            assertNeverOn()

            world.hasRole = true
            start()
            assertEquals(1, files())
        }

    @Test
    fun `switched off before it was ever on, it stays off`() =
        runBlocking {
            neverOn()
            assertTrue(backups.turnOff())

            start()
            world.run(RunReason.OVERDUE)
            world.run(RunReason.WEEKLY)

            assertNeverOn()
            assertEquals(BackupState.OFF, status().state)
        }

    @Test
    fun `before it turns itself on the status says that it will, and off then holds`() =
        runBlocking {
            neverOn(imported = false)
            assertTrue(status().willTurnOn)
            assertFalse(status().isOn)

            assertTrue(backups.turnOff())
            assertFalse(status().willTurnOn)
            world.finishImport()
            start()
            world.run(RunReason.OVERDUE)

            assertNeverOn()
            assertFalse(status().willTurnOn)
        }

    @Test
    fun `the status does not say it will turn on once it has, or where it never would`() =
        runBlocking {
            neverOn()
            world.phone.update { it.copy(settingsWereReset = true) }
            assertFalse(status().willTurnOn)
            world.phone.update { it.copy(settingsWereReset = false, phoneStateWasReset = true) }
            assertFalse(status().willTurnOn)
            world.phone.update { it.copy(phoneStateWasReset = false) }

            start()

            assertFalse(status().willTurnOn)
            world.keyFile.isLost = true
            assertFalse(status().willTurnOn)
        }

    @Test
    fun `back up now after it was switched off before ever on makes one backup and stays off`() =
        runBlocking {
            neverOn()
            assertTrue(backups.turnOff())

            backups.backUpNow()
            settle()

            assertEquals(KeyState.OPEN, world.keyFile.state())
            assertEquals(1, files())
            assertFalse(status().isOn)
            assertEquals(BackupState.OFF, status().state)
            assertEquals(START, status().lastGoodAt)
            world.now += 20 * DAY
            start()
            for (reason in listOf(RunReason.WEEKLY, RunReason.OVERDUE, RunReason.AGAIN)) {
                assertEquals(RunEnd.NotWanted, world.run(reason))
            }
            assertEquals(1, files())
            assertFalse(status().isOn)
        }

    @Test
    fun `back up now leaves a lost key and a passphrase as they are`() =
        runBlocking {
            world.keyFile.isLost = true
            assertEquals(RunEnd.Failed(BackupProblem.NO_KEY), world.run())
            assertEquals(KeyState.LOST, world.keyFile.state())

            world.keyFile.isLost = false
            assertTrue(backups.setPassphrase("made up words".toCharArray(), null))
            settle()
            world.run()
            assertEquals(KeyState.PROTECTED, world.keyFile.state())
        }

    @Test
    fun `back up now with a key that cannot be written fails for want of one`() =
        runBlocking {
            neverOn()
            world.keyFile.isReadOnly = true

            assertEquals(RunEnd.Failed(BackupProblem.NO_KEY), world.run())

            assertNeverOn()
        }

    @Test
    fun `back up now on a phone whose settings were reset does not turn backup on`() =
        runBlocking {
            neverOn()
            world.phone.update { it.copy(settingsWereReset = true) }

            assertEquals(RunEnd.Done, world.run())

            assertFalse(status().isOn)
            assertEquals(RunEnd.NotWanted, world.run(RunReason.WEEKLY))
        }

    @Test
    fun `a lost key is never made unprotected`() =
        runBlocking {
            world.finishImport()
            world.keyFile.isLost = true

            start()
            world.run(RunReason.OVERDUE)

            assertEquals(KeyState.LOST, world.keyFile.state())
            assertEquals(0, files())
        }

    @Test
    fun `settings that cannot be read turn nothing on`() =
        runBlocking {
            neverOn()
            world.settings.isUnreadable = true

            start()
            world.run(RunReason.WEEKLY)

            assertNeverOn()
        }

    @Test
    fun `settings or a phone state that were reset turn nothing on`() =
        runBlocking {
            neverOn()
            world.phone.update { it.copy(settingsWereReset = true) }
            start()
            assertNeverOn()

            world.phone.update { it.copy(settingsWereReset = false, phoneStateWasReset = true) }
            start()
            world.run(RunReason.OVERDUE)
            assertNeverOn()
        }

    @Test
    fun `the daily look turns it on and makes the first backup, and the weekly job too`() =
        runBlocking {
            for (reason in listOf(RunReason.OVERDUE, RunReason.WEEKLY)) {
                neverOn()
                world.folder.files.clear()

                assertEquals(RunEnd.Done, world.run(reason))

                assertEquals(KeyState.OPEN, world.keyFile.state())
                assertEquals(1, files())
                world.now += DAY
            }
        }

    @Test
    fun `the daily look before the import has finished does nothing`() =
        runBlocking {
            neverOn(imported = false)

            assertEquals(RunEnd.NotWanted, world.run(RunReason.OVERDUE))

            assertNeverOn()
        }

    @Test
    fun `turned on once, a start does not touch a passphrase set since`() =
        runBlocking {
            neverOn()
            start()
            assertTrue(backups.setPassphrase("made up words".toCharArray(), null))

            start()
            world.run(RunReason.WEEKLY)

            assertEquals(KeyState.PROTECTED, world.keyFile.state())
        }

    @Test
    fun `a passphrase set while it turns itself on is not lost`() {
        neverOn()
        var other: Thread? = null
        world.keyFile.afterState = {
            other =
                thread { runBlocking { backups.setPassphrase("made up words".toCharArray(), null) } }
                    .also { it.join(300) }
        }

        // As at a start, where no run holds the passphrase back.
        runBlocking { world.runner.firstOn.turnOn() }
        other?.join()
        runBlocking { settle() }

        assertTrue(world.keyFile.read() is Protection.Passphrase)
    }

    @Test
    fun `turned off while it turns itself on stays off`() {
        neverOn()
        var other: Thread? = null
        world.keyFile.afterState = {
            other = thread { runBlocking { backups.turnOff() } }.also { it.join(300) }
        }

        world.run(RunReason.OVERDUE)
        other?.join()

        assertFalse(status().isOn)
    }

    @Test
    fun `not turned on beside an unfinished restore, and on once that has ended`() =
        runBlocking {
            neverOn()
            for (state in listOf(OperationState.RUNNING, OperationState.WAITING, OperationState.PAUSED)) {
                world.restoreOf("made-up-uri", "made-up-hash", state)

                start()
                world.run(RunReason.OVERDUE)
                world.run(RunReason.WEEKLY)

                assertNeverOn()
            }

            world.restoreOf("made-up-uri", "made-up-hash", OperationState.DONE)
            assertEquals(RunEnd.Done, world.run(RunReason.OVERDUE))
        }

    @Test
    fun `without the storage permission nobody was asked for, it waits and says why, with no alert`() =
        runBlocking {
            neverOn()
            world.folder.isNotAllowed = true

            start()
            world.now += 20 * DAY
            world.run(RunReason.OVERDUE)
            world.run(RunReason.WEEKLY)

            val status = status()
            assertTrue(status.isOn)
            assertEquals(BackupState.PAUSED, status.state)
            assertEquals(BackupProblem.NEEDS_PERMISSION, status.problem)
            assertNull(status.lastGoodAt)
            assertTrue(world.alerts.problems.isEmpty())
            assertFalse(BackupAlert.FAILED in world.told())

            world.folder.isNotAllowed = false
            assertEquals(RunEnd.Done, world.run(RunReason.WEEKLY))
            assertEquals(BackupState.IDLE, status().state)
        }

    @Test
    fun `a permission taken back after a good backup is told as any failure`() =
        runBlocking {
            world.run()
            world.folder.isNotAllowed = true
            world.now += 11 * DAY

            world.run(RunReason.WEEKLY)

            assertTrue(BackupAlert.FAILED in world.told())
        }
}
