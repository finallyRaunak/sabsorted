// A restore and what the person or removal does beside it.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.removal.RemovalWorld
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private val DAYS_30_FILE = BackupRecord.Settings(mapOf("bin_limit" to BinLimit.DAYS_30.name))

class RestoreWithRemovalTest {
    @get:Rule
    internal val world = RestoreWorld()

    private val person by lazy {
        RemovalWorld(world.sync, world.scratchFolder, world.settings).also {
            it.restoring = { world.engine.isUnfinished() }
        }
    }

    private suspend fun RestoreWorld.choose(limit: BinLimit) = check(person.removal.confirmLimit(limit))

    // The limit set, the one confirmed, and whether the restore's hold is still on.
    private suspend fun RestoreWorld.limits(): List<Any?> {
        val phone = sync.phoneState.state.first()
        return listOf(settings.settings.value.binLimit, phone.confirmedBinLimit, phone.restoreSuspendsPurge)
    }

    private fun chosenWhileAdding(limit: BinLimit) =
        world.run {
            file(sms(1), DAYS_30_FILE)
            var isChosen = false
            adding.after = {
                if (!isChosen) {
                    isChosen = true
                    runBlocking { choose(limit) }
                }
            }

            restore(withSettings = true)

            assertEquals(listOf<Any?>(limit, limit, false), limits())
        }

    @Test
    fun neverChosenWhileARestoreRunsIsNotOverwritten() = chosenWhileAdding(BinLimit.NEVER)

    @Test
    fun aShorterLimitChosenWhileARestoreRunsIsNotOverwritten() = chosenWhileAdding(BinLimit.DAYS_7)

    @Test
    fun aLimitChosenAfterTheFilesWasSavedStays() =
        world.run {
            file(sms(1), DAYS_30_FILE)
            afterRebuild = { choose(BinLimit.NEVER) }

            restore(withSettings = true)

            assertEquals(listOf<Any?>(BinLimit.NEVER, BinLimit.NEVER, false), limits())
        }

    @Test
    fun theHoldStaysWhenTheSettingIsNotTheLimitTheyConfirmed() =
        world.run {
            file(sms(1))
            adding.after = {
                runBlocking {
                    choose(BinLimit.NEVER)
                    settings.update { it.copy(binLimit = BinLimit.DAYS_7) }
                }
            }

            restore()

            assertEquals(listOf<Any?>(BinLimit.DAYS_7, BinLimit.NEVER, true), limits())
        }

    @Test
    fun aLimitChosenDuringARestoreWithoutSettingsCountsOnceItIsDone() =
        world.run {
            file(sms(1))
            adding.after = { runBlocking { choose(BinLimit.DAYS_7) } }

            restore()

            assertEquals(listOf<Any?>(BinLimit.DAYS_7, BinLimit.DAYS_7, false), limits())
        }

    @Test
    fun aConfirmationBeforeTheRestoreIsWrittenDownDoesNotLiftItsHold() =
        world.run {
            file(sms(1))
            val looked = look()
            var isChosen = false
            // The time is first asked for between the hold and the operation.
            onNow = {
                if (!isChosen) {
                    isChosen = true
                    runBlocking { choose(BinLimit.DAYS_30) }
                }
            }

            check(engine.begin(looked, false))

            assertEquals(true, limits().last())
        }

    @Test
    fun aConfirmationThatEndsAfterARestoreHasBegunDoesNotLiftItsHold() =
        world.run {
            file(sms(1))
            val looked = look()
            var isBegun = false
            person.restoring = {
                val answer = engine.isUnfinished()
                if (!isBegun) {
                    isBegun = true
                    check(engine.begin(looked, false))
                }
                answer
            }

            choose(BinLimit.DAYS_30)

            assertEquals(true, limits().last())
        }

    // A backup asks whether a restore is running: the answer must be yes by the time one may start again.
    @Test
    fun aBackupIsHeldOffUntilTheRestoreSaysItRuns() =
        world.run {
            val seen = mutableListOf<Pair<Boolean, Int>>()
            onBackupFree = { seen += sync.user.backups().isRestoreRunning() to messages().size }
            file(sms(1))

            sync.phone.ready = true
            check(engine.begin(look(), false))
            assertEquals("as it begins", listOf(true to 0), seen)

            sync.phone.ready = false
            engine.goOn()
            check(state() == OperationState.PAUSED)
            seen.clear()
            sync.phone.ready = true
            engine.goOn()

            assertEquals("as a waiting one is resumed", listOf(true to 0), seen)
            assertEquals(1, messages().size)
        }

    @Test
    fun noBackupIsStoppedWhereNoRestoreIsUnfinished() =
        world.run {
            engine.goOn()

            assertEquals(0, backupsStopped)
        }
}
