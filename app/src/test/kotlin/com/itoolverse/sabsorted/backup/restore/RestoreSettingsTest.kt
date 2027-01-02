// The settings of a file: what was cleared travels, what a file lacks is left, and a failed write is told.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.run.settingsValues
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.settings.Signature
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private val WITH_LIMIT = BackupRecord.Settings(mapOf("bin_limit" to BinLimit.DAYS_30.name, "show_tags" to "false"))

class RestoreSettingsTest {
    @get:Rule
    internal val world = RestoreWorld()

    private suspend fun RestoreWorld.isSuspended() =
        sync.phoneState.state
            .first()
            .isPurgeSuspended

    private suspend fun RestoreWorld.setHere() =
        settings.update {
            it.copy(signature = Signature("Made up"), hiddenCategories = setOf(it.categoryOrder.first()))
        }

    private fun switchFile(isOn: Boolean) = BackupRecord.Settings(settingsValues(AppSettings(weeklyBackup = isOn)))

    private suspend fun RestoreWorld.switchHere(isOn: Boolean) = settings.update { it.copy(weeklyBackup = isOn) }

    private suspend fun RestoreWorld.isSwitchOn() = settings.settings.first().weeklyBackup

    // A restore may switch the weekly backup off, never on.
    @Test
    fun theWeeklyBackupStaysOffWhereThisPhoneSwitchedItOff() =
        world.run {
            switchHere(false)
            file(sms(1), switchFile(isOn = true))

            restore(withSettings = true)

            assertEquals(false, isSwitchOn())
        }

    @Test
    fun aFileThatHasTheWeeklyBackupOffSwitchesItOff() =
        world.run {
            file(sms(1), switchFile(isOn = false))

            restore(withSettings = true)

            assertEquals(false, isSwitchOn())
        }

    @Test
    fun savingTheSettingsAgainDoesNotSwitchTheWeeklyBackupOn() =
        world.run {
            file(sms(1), switchFile(isOn = true))
            settings.isSaved = false
            restore(withSettings = true)
            settings.isSaved = true
            switchHere(false)

            assertEquals(true, engine.retrySettings())

            assertEquals(false, isSwitchOn())
        }

    @Test
    fun savingTheSettingsAgainStillSwitchesTheWeeklyBackupOff() =
        world.run {
            file(sms(1), switchFile(isOn = false))
            settings.isSaved = false
            restore(withSettings = true)
            settings.isSaved = true

            assertEquals(true, engine.retrySettings())

            assertEquals(false, isSwitchOn())
        }

    @Test
    fun whatWasClearedIsClearedHereToo() =
        world.run {
            setHere()
            file(sms(1), BackupRecord.Settings(settingsValues(AppSettings())))

            restore(withSettings = true)

            val now = settings.settings.first()
            assertEquals(Signature("") to emptySet<Any>(), now.signature to now.hiddenCategories)
        }

    // As a file made before empty values were written.
    @Test
    fun aFileWithoutTheNamesChangesNothing() =
        world.run {
            setHere()
            val before = settings.settings.first()
            file(sms(1), BackupRecord.Settings(mapOf("show_tags" to "false")))

            restore(withSettings = true)

            assertEquals(before.copy(showTags = false), settings.settings.first())
        }

    @Test
    fun clearedSettingsStayHereWhereTheyWereNotAskedFor() =
        world.run {
            setHere()
            val before = settings.settings.first()
            file(sms(1), BackupRecord.Settings(settingsValues(AppSettings())))

            restore()

            assertEquals(before, settings.settings.first())
        }

    @Test
    fun aWriteThatFailsIsToldWithTheRestoreDone() =
        world.run {
            file(sms(1), WITH_LIMIT)
            settings.isSaved = false

            restore(withSettings = true)

            val told = engine.progress.first()
            assertEquals("DONE" to "SETTINGS_NOT_SAVED", state().toString() to problem())
            assertEquals("SETTINGS_NOT_SAVED", told.problem.toString())
            assertEquals(1 to true, messages().size to isSuspended())
        }

    /** A restore with the file's settings that could not be written; after it the write works again. */
    private suspend fun RestoreWorld.owed(isProtected: Boolean = false) {
        files.isProtected = isProtected
        file(sms(1), WITH_LIMIT)
        settings.isSaved = false
        restore(withSettings = true)
        settings.isSaved = true
    }

    private suspend fun RestoreWorld.told() =
        engine.progress.first().let {
            it.state.toString() to
                it.problem?.toString()
        }

    private suspend fun RestoreWorld.showsTags() = settings.settings.first().showTags

    @Test
    fun theSettingsCanBeTriedAgain() =
        world.run {
            owed()

            assertEquals(true, engine.retrySettings())

            assertEquals(listOf(false, false), listOf(showsTags(), isSuspended()))
            assertEquals("DONE" to null, told())
            assertEquals("DONE" to null, state().toString() to problem())
            assertEquals("nothing left to save", false, engine.retrySettings())
        }

    @Test
    fun aRetryThatFailsLeavesThemWaiting() =
        world.run {
            owed()
            settings.isSaved = false

            assertEquals(false, engine.retrySettings())

            assertEquals("SETTINGS_NOT_SAVED" to true, problem() to isSuspended())
            settings.isSaved = true
            assertEquals(true, engine.retrySettings())
        }

    @Test
    fun aLimitThePersonChoseSinceIsNotOverwritten() =
        world.run {
            owed()
            settings.update { it.copy(binLimit = BinLimit.NEVER) }
            sync.phoneState.update { it.copy(confirmedBinLimit = BinLimit.NEVER) }

            assertEquals(true, engine.retrySettings())

            assertEquals(BinLimit.NEVER, settings.settings.first().binLimit)
        }

    @Test
    fun aNewStartStillTellsAndStillHasTheKey() =
        world.run {
            owed(isProtected = true)
            restart()

            engine.clearLeftovers()

            assertEquals("DONE" to "SETTINGS_NOT_SAVED", told())
            assertEquals(true, engine.retrySettings())
            assertEquals(false to emptySet<Byte>(), showsTags() to files.keys.toSet())
        }

    @Test
    fun withTheKeyGoneThePassphraseIsTakenAgain() =
        world.run {
            owed(isProtected = true)
            files.canUnwrap = false
            restart()

            assertEquals(false, engine.retrySettings())
            assertEquals(true, engine.unlock(Unlock.None))
            files.canUnwrap = true

            assertEquals(true, engine.retrySettings())
            assertEquals(false, showsTags())
        }

    @Test
    fun anotherRestoreTakesThePlaceOfWhatWasStillToBeSaved() =
        world.run {
            owed()

            restore()

            assertEquals(false, engine.retrySettings())
            assertEquals(true to true, showsTags() to isSuspended())
            val problems =
                sync.user
                    .restores()
                    .all()
                    .map {
                        sync.user
                            .sends()
                            .operation(it.operationId)
                            ?.errorCode
                    }
            assertEquals(listOf<String?>(null, null), problems)
        }

    @Test
    fun thereIsNothingToTryAgainAfterARestoreThatSaved() =
        world.run {
            file(sms(1), WITH_LIMIT)
            restore(withSettings = true)

            assertEquals(false, engine.retrySettings())
        }

    @Test
    fun theSettingsOfAFileNowDamagedAreNotTaken() =
        world.run {
            owed()
            files.file = FakeFile(files.file.records, damagedAfter = 1)

            assertEquals(false, engine.retrySettings())

            assertEquals(true to "SETTINGS_NOT_SAVED", showsTags() to problem())
        }

    @Test
    fun aPhoneThatKeepsNoKeyHoldsItWhileSettingsAreOwed() =
        world.run {
            files.canWrap = false
            owed(isProtected = true)
            engine.goOn()
            files.needsKey = true

            assertEquals(true, engine.retrySettings())
        }

    // A button pressed twice, or one of an old screen: removal and the choice of another file do not wait for a run.
    @Test
    fun aRetryWithNothingOwedTakesNoLock() =
        world.run {
            locks.restore.lock()
            coroutineScope {
                val retry = async(start = CoroutineStart.UNDISPATCHED) { engine.retrySettings() }

                val answer = withTimeoutOrNull(5_000) { retry.await() }

                assertEquals("answered beside a run" to false, "answered beside a run" to answer)
                locks.restore.unlock()
            }
        }
}
