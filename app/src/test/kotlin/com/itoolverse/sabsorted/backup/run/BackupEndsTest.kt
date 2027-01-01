package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.user.OperationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The run ends before and after each step, and a new process goes on from what was saved. */
class BackupEndsTest {
    @get:Rule
    val world = BackupWorld()

    // Two good backups are there, so that the third run removes one.
    private fun reset() {
        world.folder.step = {}
        world.folder.files.clear()
        world.write { db -> db.backups().all().forEach { db.backups().delete(it.seq) } }
        world.messages(3)
        assertEquals(RunEnd.Done, world.nextDay())
        assertEquals(RunEnd.Done, world.nextDay())
    }

    private fun isWhole(uri: String) = world.read(uri).count { it is BackupRecord.Sms } == 3

    private fun afterAnEnd(at: String) {
        // Whatever happened, a good backup is there and whole. A file just removed may still have its record.
        val kept = world.records().filter { it.verifiedAt != null && it.uri in world.folder.files }
        assertTrue(at, kept.isNotEmpty())
        assertTrue(at, kept.all { isWhole(checkNotNull(it.uri)) })
        assertEquals(at, RunEnd.Done, world.nextDay())
        assertEquals(at, 2, world.records().size)
        assertTrue(at, world.records().all { it.verifiedAt != null && isWhole(checkNotNull(it.uri)) })
        assertEquals(at, 2, world.folder.files.size)
        assertEquals(at, OperationState.DONE, world.operation()?.state)
    }

    /** Runs until [arm]'s end is no longer reached, which is when every step has had one. */
    private fun everyEnd(arm: (Int) -> Unit): Int {
        var at = 1
        while (true) {
            reset()
            arm(at)
            val isDead = runCatching { world.nextDay() }.exceptionOrNull() is Died
            val wasReached = isDead || world.driver.died
            world.folder.step = {}
            world.start()
            if (!wasReached) return at - 1
            afterAnEnd("end $at")
            at++
        }
    }

    @Test
    fun `an end before or after anything done with the folder`() {
        val ends =
            everyEnd { end ->
                var seen = 0
                world.folder.step = {
                    if (world.driver.died || ++seen == end) {
                        world.driver.dieAt = 0
                        throw Died()
                    }
                }
            }

        assertTrue("$ends", ends >= 20)
    }

    @Test
    fun `an end at any write to the database`() {
        val ends = everyEnd { end -> world.driver.dieAt = world.driver.steps + end }

        assertTrue("$ends", ends >= 10)
    }
}
