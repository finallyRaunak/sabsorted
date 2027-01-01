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

    // A start of the process is any start, also one for a message that arrived.
    @Test
    fun startsAloneNeitherUseUpNorLengthenTheWait() =
        world.run {
            begunWithNoRoom()

            repeat(12) {
                restart()
                engine.goOn()
            }

            assertEquals("STORAGE_FULL", problem())
            assertEquals(List(13) { 0 }, roomWaits)
        }

    @Test
    fun eachWaitThatEndsCountsAndThenThereAreNoMore() =
        world.run {
            begunWithNoRoom()

            repeat(12) {
                restart()
                engine.countRoomWait()
                engine.goOn()
            }

            assertEquals(List(8) { it }, roomWaits)
        }

    @Test
    fun theWaitThatEndsIsCountedAndThenTheRestoreIsRun() =
        world.run {
            begunWithNoRoom()
            val asked = mutableListOf<String>()
            val source =
                object : RestoreSourceProvider {
                    var isAllowed = true

                    override suspend fun restores(): Restores = engine

                    override fun mayDoLongWork() = isAllowed
                }

            roomWaitOver(source, workInto(asked))
            engine.goOn()
            source.isAllowed = false
            roomWaitOver(source, workInto(asked))
            engine.goOn()

            assertEquals(listOf(0, 1, 1), roomWaits)
            assertEquals(listOf(RESTORE_WORK, RESTORE_WORK), asked)
        }

    @Test
    fun aNewRestoreTakesBackThePendingWait() =
        world.run {
            begunWithNoRoom()
            val before = roomWaitsDropped
            free = Long.MAX_VALUE

            check(engine.begin(look(), false))

            assertEquals(before + 1, roomWaitsDropped)
        }

    private fun workInto(names: MutableList<String>) =
        object : UniqueWork {
            override fun enqueue(
                name: String,
                policy: ExistingWorkPolicy,
                request: OneTimeWorkRequest,
            ) {
                names += name
            }

            override fun cancel(name: String) = Unit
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
        // Not the restore's own work, which must not wait for this. A pending one is neither replaced nor put off.
        assertEquals(setOf("restore_room" to ExistingWorkPolicy.KEEP), asked.map { it.first to it.second }.toSet())
        assertTrue(
            asked.all {
                it.third.workSpec.input.keyValueMap
                    .isEmpty()
            },
        )
    }
}
