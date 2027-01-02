package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.KeyState
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.BackupAlert
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.concurrent.thread

class SwitchedBackupsTest {
    @get:Rule
    val world = BackupWorld()

    private val jobs = FakeScheduler()
    private val keys = QuickKeys()

    private val app = CoroutineScope(Job() + Dispatchers.Unconfined)

    // What was started in the app has ended.
    private suspend fun settle() =
        app.coroutineContext.job.children
            .toList()
            .joinAll()

    // Before the databases are closed.
    @After
    fun ended() = runBlocking { settle() }

    private val backups by lazy {
        SwitchedBackups(
            world.runner,
            world.parts,
            keys,
            world.phone,
            jobs,
            app,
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
            assertTrue(world.folder.files.isEmpty())
        }

    private fun files() = world.folder.files.size

    @Test
    fun `turning backup on makes a backup at once, and so does each change of protection`() =
        runBlocking {
            neverOn()

            assertTrue(backups.turnOn())
            settle()
            assertEquals(1, files())
            assertTrue(backups.setPassphrase(passphrase(), null))
            settle()
            assertTrue(world.records().last().isProtected)
            world.now += DAY
            assertTrue(backups.removePassphrase())
            settle()

            assertFalse(world.records().last().isProtected)
            assertEquals(START + DAY, world.records().last().verifiedAt)
        }

    @Test
    fun `back up now runs in the app, off or on`() =
        runBlocking {
            world.settings.update { it.copy(weeklyBackup = false) }

            backups.backUpNow()
            settle()

            assertEquals(1, files())
        }

    @Test
    fun `a passphrase set during a run leaves one new backup, protected`() =
        runBlocking {
            world.messages(3)
            val go = CompletableDeferred<Unit>()
            val reached = CompletableDeferred<Unit>()
            world.store.afterRead = { if (reached.complete(Unit)) go.await() }
            backups.backUpNow()
            withTimeout(5_000) { reached.await() }

            val set = async { backups.setPassphrase(passphrase(), null) }
            yield()
            go.complete(Unit)
            assertTrue(set.await())
            settle()

            assertTrue(world.records().single().isProtected)
        }

    @Test
    fun `turning off shows off, and takes the alerts away`() =
        runBlocking {
            world.folder.isThere = false
            world.run(RunReason.WEEKLY)
            assertEquals(BackupState.PAUSED, status().state)

            assertTrue(backups.turnOff())

            assertEquals(BackupState.OFF, status().state)
            assertTrue(world.told().isEmpty())
            assertTrue(world.alerts.removed.isNotEmpty())
        }

    @Test
    fun `a passphrase set while backup is being turned on is not lost`() {
        neverOn()
        var other: Thread? = null
        world.keyFile.afterState = {
            other = thread { runBlocking { backups.setPassphrase(passphrase(), null) } }.also { it.join(300) }
        }

        runBlocking { backups.turnOn() }
        other?.join()
        runBlocking { settle() }

        assertEquals(KeyState.PROTECTED, world.keyFile.state())
    }

    @Test
    fun `the status tells how many messages the last backup is without`() =
        runBlocking {
            world.content.plainPart(1, 0)
            world.store.add(storedMms())
            world.reading.broken += MessageRef(MessageKind.MMS, 1)

            world.run()

            assertEquals(1, status().unreadable)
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
            world.hasRole = false
            // The backup it asks for waits for the role, so that the last good one is still without a passphrase.
            backups.setPassphrase(passphrase(), null)
            settle()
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
    fun `a picked folder is kept and a backup made`() =
        runBlocking {
            assertTrue(backups.useFolder("made-up-tree"))
            settle()

            assertEquals(
                "made-up-tree",
                world.phone.state
                    .first()
                    .backupFolder,
            )
            assertEquals(1, files())
        }

    // A weekly run held at its first read.
    private fun CoroutineScope.held(go: CompletableDeferred<Unit>): Pair<Deferred<RunEnd>, CompletableDeferred<Unit>> {
        val reached = CompletableDeferred<Unit>()
        world.store.afterRead = { if (reached.complete(Unit)) go.await() }
        return async { world.runner.run(RunReason.WEEKLY) } to reached
    }

    @Test
    fun `turning off does not wait for the run in hand, which then ends`() =
        runBlocking {
            world.messages(3)
            val go = CompletableDeferred<Unit>()
            val (run, reached) = held(go)
            withTimeout(5_000) { reached.await() }

            assertTrue(withTimeoutOrNull(2_000) { backups.turnOff() } == true)
            go.complete(Unit)

            assertEquals(RunEnd.NotWanted, run.await())
            assertEquals(0, files())
        }

    @Test
    fun `choosing a folder does not wait for the run in hand, which starts again`() =
        runBlocking {
            world.messages(3)
            val go = CompletableDeferred<Unit>()
            val (run, reached) = held(go)
            withTimeout(5_000) { reached.await() }

            assertTrue(withTimeoutOrNull(2_000) { backups.useFolder("made-up-tree") } == true)
            go.complete(Unit)
            run.await()
            settle()

            assertEquals(1, files())
        }

    @Test
    fun `a run that fails after backup was turned off tells nothing`() =
        runBlocking {
            world.messages(3)
            var isOff = false
            world.folder.step = {
                if (it == "before publish" && !isOff) {
                    isOff = true
                    runBlocking { backups.turnOff() }
                    world.folder.files.clear()
                }
            }

            assertTrue(world.run(RunReason.WEEKLY) is RunEnd.Failed)

            assertTrue(world.alerts.problems.isEmpty())
        }

    @Test
    fun `turned off while it is being turned on stays off`() {
        neverOn()
        var other: Thread? = null
        world.keyFile.afterState = {
            other = thread { runBlocking { backups.turnOff() } }.also { it.join(300) }
        }

        runBlocking { backups.turnOn() }
        other?.join()
        runBlocking { settle() }

        assertFalse(status().isOn)
    }

    // A weekly or overdue run held at its first read, then stopped for [work], which is done before it goes on.
    private fun CoroutineScope.stoppedFor(
        reason: RunReason,
        work: suspend () -> Unit,
    ): Deferred<RunEnd> {
        val go = CompletableDeferred<Unit>()
        val reached = CompletableDeferred<Unit>()
        world.store.afterRead = { if (reached.complete(Unit)) go.await() }
        val run = async { world.runner.run(reason) }
        return async {
            reached.await()
            val stop = async { world.runner.stopFor(work) }
            yield()
            go.complete(Unit)
            stop.await()
            run.await()
        }
    }

    @Test
    fun `turned off while it is stopped, an automatic run does not start again`() =
        runBlocking {
            world.messages(3)
            for (reason in listOf(RunReason.WEEKLY, RunReason.OVERDUE)) {
                world.settings.update { it.copy(weeklyBackup = true) }

                val run = stoppedFor(reason) { backups.turnOff() }

                assertEquals(RunEnd.NotWanted, run.await())
                assertEquals(0, files())
            }
        }

    @Test
    fun `turned off and on again while it is stopped, the run ends and the new one is made`() =
        runBlocking {
            world.messages(3)

            val run =
                stoppedFor(RunReason.WEEKLY) {
                    backups.turnOff()
                    backups.turnOn()
                }

            assertEquals(RunEnd.NotWanted, run.await())
            settle()
            assertEquals(1, files())
        }

    @Test
    fun `a tap is carried out whatever the switch says while it is stopped`() =
        runBlocking {
            world.messages(3)

            val run = stoppedFor(RunReason.ASKED) { backups.turnOff() }

            assertEquals(RunEnd.Done, run.await())
            assertEquals(1, files())
        }

    @Test
    fun `a switch that settings turned off ends a run before its file is shown`() =
        runBlocking {
            world.messages(3)
            var isShown = false
            world.folder.step = { if (it == "before publish") isShown = true }
            // As a restore of settings does: nobody tells the runner.
            world.store.afterRead = { world.settings.update { it.copy(weeklyBackup = false) } }

            assertEquals(RunEnd.NotWanted, world.runner.run(RunReason.WEEKLY))

            assertFalse(isShown)
            assertEquals(0, files())
        }

    @Test
    fun `turned off while the backup asked for by turning on waits, none is made`() =
        runBlocking {
            world.messages(3)
            world.settings.update { it.copy(weeklyBackup = false) }
            val go = CompletableDeferred<Unit>()
            val reached = CompletableDeferred<Unit>()
            world.store.afterRead = { if (reached.complete(Unit)) go.await() }
            backups.backUpNow()
            withTimeout(5_000) { reached.await() }

            backups.turnOn()
            backups.turnOff()
            go.complete(Unit)
            settle()

            // The tap's own file only.
            assertEquals(1, files())
        }
}
