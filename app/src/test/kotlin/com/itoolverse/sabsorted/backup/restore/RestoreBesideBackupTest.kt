// The real backup runner beside the real restore engine, with one set of locks, as di/ joins them.

package com.itoolverse.sabsorted.backup.restore

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.backup.FakeContent
import com.itoolverse.sabsorted.backup.PhoneContent
import com.itoolverse.sabsorted.backup.StoredUnsentStates
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.run.BackupAlerts
import com.itoolverse.sabsorted.backup.run.BackupProblem
import com.itoolverse.sabsorted.backup.run.FakeFolder
import com.itoolverse.sabsorted.backup.run.FakeKeyFile
import com.itoolverse.sabsorted.backup.run.MemoryNotes
import com.itoolverse.sabsorted.backup.run.RunEnd
import com.itoolverse.sabsorted.backup.run.RunReason
import com.itoolverse.sabsorted.backup.run.RunnerParts
import com.itoolverse.sabsorted.backup.run.StepBackupRunner
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.sync.UnmatchedNotes
import com.itoolverse.sabsorted.data.sync.toOwnNumbers
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.itoolverse.sabsorted.backup.run.FakeSettings as BackupSettings

private const val IN_FILE = 120
private const val BEFORE = 1
private const val LIMIT_MS = 30_000L
private const val SETTLE_MS = 300L

/** One place a coroutine is held at, once. */
private class Gate {
    var isArmed = false
    val reached = CompletableDeferred<Unit>()
    val go = CompletableDeferred<Unit>()

    suspend fun pass() {
        if (!isArmed) return
        isArmed = false
        reached.complete(Unit)
        go.await()
    }
}

internal class RestoreBesideBackupTest {
    @get:Rule
    val world = RestoreWorld()

    private val folder = FakeFolder()
    private val reading = Gate()
    private val lastStep = Gate()
    private val adding = Gate()

    /** Told as a restore asks for the backups to be stopped. */
    private var onStop: () -> Unit = {}
    private lateinit var runner: StepBackupRunner
    private lateinit var engine: RestoreEngine

    private fun own(): OwnNumbers {
        val states = world.sync.phoneState.state
        val held = runBlocking { states.first() }
        return held.toOwnNumbers()
    }

    private fun heldReading(): MessageStore =
        object : MessageStore by world.sync.store {
            override suspend fun read(refs: Collection<MessageRef>) =
                reading.pass().let {
                    world.sync.store.read(refs)
                }

            override suspend fun stubs(
                kind: MessageKind,
                afterId: Long,
                limit: Int,
            ) = reading.pass().let { world.sync.store.stubs(kind, afterId, limit) }
        }

    // Asked at each hold that adds: held at the second one, with a batch in.
    private fun heldAdding(): MessageStore =
        object : MessageStore by world.sync.store {
            override suspend fun highestIds() =
                world.sync.store
                    .highestIds()
                    .also { if (world.adding.writes.size >= 50) adding.pass() }
        }

    private fun runnerParts(): RunnerParts {
        val sync = world.sync
        val content =
            PhoneContent(
                heldReading(),
                FakeContent(),
                StoredUnsentStates(sync.databases),
                { own() },
                world.scratchFolder.resolve("spool"),
            )
        return RunnerParts(
            sync.databases,
            content,
            folder,
            FakeKeyFile(),
            sync.phone,
            BackupSettings(),
            MemoryNotes(),
            BackupAlerts({ FakeMessageAlerts() }, sync.phoneState),
            world.locks,
            sync.phone,
            "1.0.0",
            { lastStep.pass().let { 0 } },
        )
    }

    private fun restorePhone() =
        RestorePhone(
            heldAdding(),
            world.adding,
            world.sync.phone,
            world.sync.phone,
            world.sync.phone,
            { own() },
            freeBytes = { world.free },
        )

    private fun restoreData(): RestoreData {
        val sync = world.sync
        return RestoreData(
            sync.databases,
            sync.writer,
            rebuild = { sync.rebuild.run() },
            sync.lock,
            sync.catchUp,
            lightPass = { sync.pass.run() },
            unmatched = {
                UnmatchedNotes(sync.store, sync.databases, sync.writer, sync.phone, { own() }).tryAgain()
            },
            sync.phoneState,
            world.settings,
        )
    }

    private fun restoreHost() =
        RestoreHost(
            world.files,
            world.locks,
            world.scratchFolder,
            BundledSQLiteDriver(),
            xmlKeeps = ::keptByXml,
            schedule = {},
            withBackupStopped = { work ->
                onStop()
                runner.stopFor { work() }
            },
            waitForRoom = {},
            dropRoomWait = {},
            refreshAlerts = {},
        )

    private fun join() {
        runner = StepBackupRunner(runnerParts(), Dispatchers.Default)
        engine = RestoreEngine(restorePhone(), restoreData(), restoreHost(), Dispatchers.Default)
    }

    private fun run(test: suspend CoroutineScope.() -> Unit) =
        runBlocking {
            world.sync.store.add(storedSms(id = 1, body = "Made-up message already here", dateMs = TIME - 1))
            world.file(*Array(IN_FILE) { sms(it + 1) })
            join()
            withTimeout(LIMIT_MS) { test() }
        }

    private suspend fun begin() = check(engine.begin(world.look(), false, false))

    /** Leaves the restore paused, with the first batch in. */
    private suspend fun pausedHalfWay(): Int {
        begin()
        world.adding.after = { if (world.adding.writes.size == 50) world.free = 0 }
        engine.goOn()
        world.adding.after = {}
        world.free = Long.MAX_VALUE
        assertEquals(OperationState.PAUSED, world.state())
        return world.messages().size.also { check(it in BEFORE + 1 until BEFORE + IN_FILE) }
    }

    private fun CoroutineScope.backUp(): Deferred<RunEnd> = async(Dispatchers.Default) { runner.run(RunReason.WEEKLY) }

    private fun CoroutineScope.goOn() = async(Dispatchers.Default) { engine.goOn() }

    /** How many SMS each file that was found good holds. */
    private suspend fun good(): List<Int> =
        world.sync.databases
            .requireUser { it.backups().all() }
            .filter { it.verifiedAt != null }
            .map { row ->
                var count = 0
                val bytes = checkNotNull(folder.files[row.uri]).bytes
                BackupReader().read({ ByteArrayInputStream(bytes) }, Unlock.None) {
                    if (it is BackupRecord.Sms) count++
                }
                count
            }

    private suspend fun weeklyOn() {
        // The switch of [BackupSettings] is on from the start, as for a person who turned backup on.
        assertEquals(RunEnd.Done, runner.run(RunReason.WEEKLY))
    }

    @Test
    fun aWeeklyBackupWhileARestoreAddsMakesNoFileAndTheNextOneHoldsAll() =
        run {
            begin()
            adding.isArmed = true
            val restore = goOn()
            adding.reached.await()

            assertEquals(RunEnd.Failed(BackupProblem.RESTORE_RUNNING), backUp().await())
            assertEquals(emptyList<Int>(), good())
            adding.go.complete(Unit)
            restore.await()

            assertEquals(OperationState.DONE, world.state())
            weeklyOn()
            assertEquals(listOf(BEFORE + IN_FILE), good())
        }

    private suspend fun CoroutineScope.goesOnBeside(gate: Gate) {
        pausedHalfWay()
        gate.isArmed = true
        val backup = backUp()
        gate.reached.await()
        val asked = CompletableDeferred<Unit>()
        onStop = { asked.complete(Unit) }

        val restore = goOn()
        asked.await()
        delay(SETTLE_MS)
        gate.go.complete(Unit)

        assertEquals(RunEnd.Failed(BackupProblem.RESTORE_RUNNING), backup.await())
        restore.await()
        assertEquals(OperationState.DONE, world.state())
        assertEquals(emptyList<Int>(), good())
        weeklyOn()
        assertEquals(listOf(BEFORE + IN_FILE), good())
    }

    @Test
    fun aPausedRestoreThatGoesOnStopsABackupThatIsReading() = run { goesOnBeside(reading) }

    @Test
    fun aPausedRestoreThatGoesOnStopsABackupAtItsLastStepBeforeTheFileIsShown() = run { goesOnBeside(lastStep) }

    @Test
    fun aPausedRestoreThatGoesOnStopsABackupWhoseFileIsShownAndNotYetMarked() =
        run {
            pausedHalfWay()
            val shown = CountDownLatch(1)
            val release = CountDownLatch(1)
            folder.step = {
                if (it == "after publish" && shown.count > 0) {
                    shown.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
            }
            val backup = backUp()
            check(shown.await(10, TimeUnit.SECONDS))
            val asked = CompletableDeferred<Unit>()
            onStop = { asked.complete(Unit) }

            val restore = goOn()
            asked.await()
            delay(SETTLE_MS)
            release.countDown()

            assertEquals(RunEnd.Failed(BackupProblem.RESTORE_RUNNING), backup.await())
            restore.await()
            assertEquals(emptyList<Int>(), good())
            assertEquals(0, folder.files.size)
        }

    @Test
    fun aBackupThatWaitsBehindOtherWorkRunsAfterTheRestoreHasClaimedAndEnds() =
        run {
            pausedHalfWay()
            val held = CompletableDeferred<Unit>()
            val let = CompletableDeferred<Unit>()
            val other =
                async(Dispatchers.Default) {
                    runner.stopFor {
                        held.complete(Unit)
                        let.await()
                    }
                }
            held.await()
            val backup = backUp()
            adding.isArmed = false
            val restore = goOn()
            delay(SETTLE_MS)
            let.complete(Unit)
            other.await()

            // Before the claim the phone holds what the pause left; after it, no file is made.
            val end = backup.await()
            restore.await()
            assertEquals(OperationState.DONE, world.state())
            good().forEach { check(it == BEFORE + IN_FILE || end == RunEnd.Done) }
            weeklyOn()
            assertEquals(BEFORE + IN_FILE, good().last())
        }

    // By design: a restore that waits stops no backup, and the file holds what the phone holds then.
    @Test
    fun aBackupBesideAPausedRestoreHoldsWhatThePhoneHolds() =
        run {
            val half = pausedHalfWay()

            weeklyOn()

            assertEquals(listOf(half), good())
            goOn().await()
            weeklyOn()
            assertEquals(listOf(half, BEFORE + IN_FILE), good())
        }
}
