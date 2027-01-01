package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.KeyState
import com.itoolverse.sabsorted.data.settings.BackupAlert
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SwitchedBackupsTest {
    @get:Rule
    val world = BackupWorld()

    private val jobs = FakeScheduler()
    private val keys = QuickKeys()

    private val backups by lazy {
        SwitchedBackups(
            world.runner,
            world.parts,
            keys,
            world.phone,
            jobs,
            Dispatchers.Unconfined,
            Dispatchers.Unconfined,
        )
    }

    private fun status() = runBlocking { backups.status.first() }

    private fun passphrase() = "made up words".toCharArray()

    private fun neverOn() {
        world.keyFile.isNeverOn = true
        runBlocking { world.settings.update { it.copy(weeklyBackup = false) } }
    }

    @Test
    fun `turning on makes an open key only where there never was one, and off keeps it`() =
        runBlocking {
            neverOn()
            assertEquals(BackupState.OFF, status().state)

            assertTrue(backups.turnOn())

            assertEquals(KeyState.OPEN, world.keyFile.state())
            assertEquals(1, jobs.scheduled)
            assertTrue(status().isOn)
            assertTrue(backups.setPassphrase(passphrase(), "made-up hint"))
            assertTrue(backups.turnOff())
            assertFalse(status().isOn)
            assertTrue(backups.turnOn())
            assertEquals(KeyState.PROTECTED, world.keyFile.state())
        }

    @Test
    fun `turning on never replaces a lost key`() =
        runBlocking {
            world.keyFile.isLost = true

            assertTrue(backups.turnOn())

            assertEquals(KeyState.LOST, world.keyFile.state())
        }

    @Test
    fun `a passphrase that is refused changes nothing and is cleared`() =
        runBlocking {
            for (typed in listOf("short".toCharArray(), passphrase())) {
                val hint = if (typed.size > 5) "it is made up words" else null

                assertFalse(backups.setPassphrase(typed, hint))

                assertArrayEquals(CharArray(typed.size), typed)
            }
            keys.canDerive = false
            assertFalse(backups.setPassphrase(passphrase(), null))
            assertEquals(KeyState.OPEN, world.keyFile.state())
            assertTrue(jobs.asked.isEmpty())
        }

    @Test
    fun `a change of passphrase asks for a backup at once`() =
        runBlocking {
            assertTrue(backups.setPassphrase(passphrase(), null))
            assertTrue(backups.removePassphrase())

            assertEquals(listOf(true, true), jobs.asked)
            assertEquals(KeyState.OPEN, world.keyFile.state())
        }

    @Test
    fun `removing a passphrase opens a lost key, and makes none where there never was one`() =
        runBlocking {
            world.keyFile.isLost = true
            assertTrue(backups.removePassphrase())
            assertEquals(KeyState.OPEN, world.keyFile.state())
            neverOn()
            assertFalse(backups.removePassphrase())
            assertEquals(KeyState.NEVER_ON, world.keyFile.state())
        }

    @Test
    fun `the status tells the last good backup, whether it was protected, and what went wrong`() =
        runBlocking {
            world.run()
            backups.setPassphrase(passphrase(), null)
            world.hasRole = false
            world.now += 11 * DAY
            world.run(RunReason.WEEKLY)

            val status = status()

            assertEquals(BackupState.PAUSED, status.state)
            assertEquals(BackupProblem.NO_ROLE, status.problem)
            assertEquals(START, status.lastGoodAt)
            assertEquals(false, status.lastGoodProtected)
            assertEquals(START, status.overdueSince)
            assertEquals(2, status.notSaved)
        }

    @Test
    fun `answering a sharp drop ends the question and its alert`() =
        runBlocking {
            world.messages(10)
            world.run()
            world.messages(1)
            world.nextDay()
            assertTrue(status().needsAnswer)

            backups.answerDrop(keepOld = true)

            assertFalse(status().needsAnswer)
            assertFalse(BackupAlert.SMALLER in world.told())
        }

    @Test
    fun `a picked folder is kept and a backup asked for`() =
        runBlocking {
            assertTrue(backups.useFolder("made-up-tree"))

            assertEquals(
                "made-up-tree",
                world.phone.state
                    .first()
                    .backupFolder,
            )
            assertEquals(1, jobs.asked.size)
        }
}
