package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

// The two sides of showing the file, both after the last look the run takes while it still writes.
private val LATE = listOf("before publish", "after publish")

/** What arrives when the file is all but done: until it is marked good, it is still not a backup. */
class BackupLateStopTest {
    @get:Rule
    val world = BackupWorld()

    private val jobs = mutableListOf<Job>()

    private fun meanwhile(work: suspend () -> Unit) {
        jobs += CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) { work() }
    }

    // One good backup is there, and [work] arrives once, at [point] of the next one.
    private fun at(
        point: String,
        work: () -> Unit,
    ) {
        world.folder.step = {}
        world.folder.files.clear()
        world.write { db -> db.backups().all().forEach { db.backups().delete(it.seq) } }
        world.messages(3)
        assertEquals(point, RunEnd.Done, world.nextDay())
        world.folder.step = {
            if (it == point) {
                world.folder.step = {}
                work()
            }
        }
    }

    private fun messagesOfNewest() = world.read(world.newest()).count { it is BackupRecord.Sms }

    @Test
    fun `a stop leaves the file unmarked, and a new backup follows the work`() {
        for (point in LATE) {
            var held = emptyList<Long>()
            at(point) {
                meanwhile {
                    world.runner.stopFor {
                        held = world.records().filter { it.verifiedAt != null }.map { it.seq }
                        assertEquals(1, world.folder.files.size)
                        world.remove(2)
                    }
                }
            }
            val older = world.records().single().seq

            assertEquals(point, RunEnd.Done, world.nextDay(RunReason.WEEKLY))
            runBlocking { jobs.joinAll() }

            assertEquals(point, listOf(older), held)
            assertEquals(point, 2, world.folder.files.size)
            assertEquals(point, 2, messagesOfNewest())
        }
    }

    @Test
    fun `a switch-off leaves the file of an automatic run unmarked, and no new one follows`() {
        for (point in LATE) {
            at(point) { meanwhile { world.runner.switchedOff() } }

            assertEquals(point, RunEnd.NotWanted, world.nextDay(RunReason.WEEKLY))

            assertEquals(point, 1, world.folder.files.size)
            assertEquals(point, 1, world.records().size)
        }
    }

    @Test
    fun `a switch-off does not undo a backup that was asked for`() {
        for (point in LATE) {
            at(point) { meanwhile { world.runner.switchedOff() } }

            assertEquals(point, RunEnd.Done, world.nextDay(RunReason.ASKED))

            assertEquals(point, 2, world.records().size)
        }
    }

    @Test
    fun `another folder picked then makes the backup again`() {
        for (point in LATE) {
            at(point) { meanwhile { world.runner.folderMoved() } }

            assertEquals(point, RunEnd.Done, world.nextDay())

            assertEquals(point, 2, world.folder.files.size)
            assertEquals(point, 2, world.records().size)
        }
    }

    @Test
    fun `a job cancelled just as the file is marked leaves the backup done`() =
        runBlocking {
            world.messages(3)
            var isAsked = false
            var times = 0
            val run = async(start = CoroutineStart.LAZY) { world.runner.run(RunReason.WEEKLY) }
            world.folder.step = { if (it == "after publish") isAsked = true }
            world.onNow = {
                // The first time after the file is shown is the mark; the second is the end of the operation.
                if (isAsked && ++times == 2) {
                    run.cancel()
                }
            }

            run.join()

            assertTrue(world.records().single().verifiedAt != null)
            assertEquals(OperationState.DONE, world.operation()?.state)
            assertTrue(world.alerts.problems.isEmpty())
        }

    @Test
    fun `neither a stop nor a switch-off gets in between the decision and the mark`() {
        world.messages(3)
        var isAsked = false
        var wasCounted = true
        var wasStopCounted = true
        var wasMoveDone = true
        world.folder.step = { if (it == "after publish") isAsked = true }
        // The time of the mark is asked inside the write that makes it.
        world.onNow = {
            if (isAsked) {
                isAsked = false
                meanwhile { world.runner.stopFor {} }
                wasStopCounted = world.runner.isStopWanted
                meanwhile { world.runner.folderMoved() }
                wasMoveDone = jobs.last().isCompleted
                meanwhile { world.runner.switchedOff() }
                wasCounted = jobs.last().isCompleted
            }
        }

        assertEquals(RunEnd.Done, world.run(RunReason.WEEKLY))
        runBlocking { jobs.joinAll() }

        assertFalse(wasCounted)
        assertFalse(wasStopCounted)
        assertFalse(wasMoveDone)
        assertTrue(world.records().single().verifiedAt != null)
    }
}
