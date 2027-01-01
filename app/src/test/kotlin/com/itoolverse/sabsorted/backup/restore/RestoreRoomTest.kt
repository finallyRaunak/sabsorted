// A restore that waits for storage is tried again once there is room, a bounded number of times.

package com.itoolverse.sabsorted.backup.restore

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.data.sync.UniqueWork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val MINUTE = 60_000L

class RestoreRoomTest {
    @get:Rule
    internal val world = RestoreWorld()

    private suspend fun RestoreWorld.begunWithNoRoom() {
        file(sms(1))
        check(engine.begin(look(), false))
        free = 0
        engine.goOn()
    }

    @Test
    fun eachWaitForStorageIsAskedForOnceAndThenNoMore() =
        world.run {
            begunWithNoRoom()
            assertEquals("STORAGE_FULL" to listOf(0), problem() to roomWaits)

            // The count is kept with the restore, not with the process.
            repeat(12) {
                restart()
                engine.goOn()
            }

            assertEquals(List(8) { it }, roomWaits)
        }

    @Test
    fun withRoomAgainTheRestoreFinishes() =
        world.run {
            begunWithNoRoom()
            free = Long.MAX_VALUE

            engine.goOn()

            assertEquals("DONE" to 1, state().toString() to messages().size)
            assertEquals(listOf(0), roomWaits)
        }

    @Test
    fun anyOtherWaitAsksForNone() =
        world.run {
            file(sms(1))
            check(engine.begin(look(), false))
            sync.phone.ready = false

            engine.goOn()

            assertEquals("NO_ROLE" to emptyList<Int>(), problem() to roomWaits)
        }

    @Test
    fun theWaitIsForStorageAndGrowsToItsLongest() {
        val asked = mutableListOf<Triple<String, ExistingWorkPolicy, OneTimeWorkRequest>>()
        val work =
            object : UniqueWork {
                override fun enqueue(
                    name: String,
                    policy: ExistingWorkPolicy,
                    request: OneTimeWorkRequest,
                ) {
                    asked += Triple(name, policy, request)
                }

                override fun cancel(name: String) = Unit
            }

        listOf(0, 1, 4, 7).forEach { scheduleRestoreWhenRoom(work, it) }

        assertEquals(
            listOf(15L, 30L, 240L, 360L).map { it * MINUTE },
            asked.map { it.third.workSpec.initialDelay },
        )
        assertTrue(
            asked.all {
                it.third.workSpec.constraints
                    .requiresStorageNotLow()
            },
        )
        // Not the restore's own work, which must not wait for this.
        assertEquals(setOf("restore_room" to ExistingWorkPolicy.REPLACE), asked.map { it.first to it.second }.toSet())
        assertTrue(
            asked.all {
                it.third.workSpec.input.keyValueMap
                    .isEmpty()
            },
        )
    }
}
