package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.SettingsUnavailable
import com.itoolverse.sabsorted.data.settings.Theme
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private val SHOWS = AppSettings(hideOnLockScreen = false, copyCodesAutomatically = true, copyCodesWhileLocked = true)

class SnapshottedSettingsTest {
    private val owing = CoroutineScope(SupervisorJob())

    private class Store : SettingsRepository {
        var now = AppSettings()
        var readable = true
        var writable = true
        var onUpdate: suspend () -> Unit = {}
        override val settings = flow { if (readable) emit(now) else throw SettingsUnavailable() }

        override suspend fun update(change: (AppSettings) -> AppSettings): Boolean {
            onUpdate()
            if (writable) now = change(now)
            return writable
        }
    }

    @get:Rule
    val databases = TestDatabases()

    private val store = Store()
    private val file = FakeAlertStateFile()
    private var writes = 0

    private val counted =
        object : AlertStateFile by file {
            override fun update(change: (AlertState?) -> AlertState?) = file.update(change).also { writes++ }
        }

    private val keeper by lazy {
        val open = OpenDatabases({ databases.user }, { databases.derived })
        SnapshotKeeper(counted, open, store, FakePhoneState(), owing) { emptyMap() }
    }

    private val settings by lazy { SnapshottedSettings(store) { keeper } }

    private fun privacy() = checkNotNull(file.state).privacy

    @Test
    fun hidingMoreIsInTheFileBeforeItIsSavedAndShowingMoreOnlyAfter() =
        runBlocking {
            keeper.refresh()
            var atTheSave: AlertPrivacy? = null
            store.onUpdate = { atTheSave = privacy() }

            assertTrue(settings.update { SHOWS })
            assertTrue("still hidden", checkNotNull(atTheSave).hideOnLockScreen)
            assertFalse(privacy().hideOnLockScreen)
            assertTrue(privacy().copyCodesAutomatically)

            assertTrue(settings.update { it.copy(hideOnLockScreen = true, copyButtonInAlerts = false) })
            assertTrue(checkNotNull(atTheSave).hideOnLockScreen)
            assertFalse(checkNotNull(atTheSave).copyButtonInAlerts)
            assertTrue(privacy().hideOnLockScreen)
        }

    @Test
    fun aChangeOfNothingTheAlertsReadTouchesNoFile() =
        runBlocking {
            keeper.refresh()
            val before = writes

            assertTrue(settings.update { it.copy(theme = Theme.DARK) })

            assertEquals(before, writes)
            assertEquals(Theme.DARK, store.now.theme)
            assertEquals(Theme.DARK, settings.settings.first().theme)
        }

    @Test
    fun aSaveThatFailsLeavesTheFileAsItWas() =
        runBlocking {
            keeper.refresh()
            val before = file.state
            store.writable = false

            assertFalse(settings.update { it.copy(copyButtonInAlerts = false) })

            assertEquals(before, file.state)
        }

    @Test
    fun hidingMoreThatCannotBeKeptFromTheFileIsNotSaved() =
        runBlocking {
            store.now = SHOWS
            keeper.refresh()
            file.writes = false
            file.deletes = false

            assertFalse(settings.update { it.copy(hideOnLockScreen = true) })

            assertEquals(SHOWS, store.now)
        }

    @Test
    fun whileTheSettingsCannotBeReadAllIsHiddenBeforeTheSave() =
        runBlocking {
            store.now = SHOWS
            keeper.refresh()
            var atTheSave: AlertPrivacy? = null
            store.onUpdate = { atTheSave = privacy() }
            store.readable = false

            settings.update { it }

            val hidden = checkNotNull(atTheSave)
            assertEquals(AlertPrivacy(false, true, false, false, false), hidden)
        }

    // Judged against the settings from before the first, the second would seem to change nothing for the alerts.
    @Test
    fun aChangeThatUndoesOneUnderWayIsJudgedAfterIt() =
        runBlocking {
            keeper.refresh()
            val first = CompletableDeferred<Unit>()
            val second = CompletableDeferred<Unit>()
            var saves = 0
            store.onUpdate = { if (++saves == 1) first.await() else second.await() }

            val shows = async { settings.update { it.copy(hideOnLockScreen = false) } }
            val hides = async { settings.update { it.copy(hideOnLockScreen = true) } }
            repeat(20) { yield() }
            first.complete(Unit)
            shows.await()
            second.complete(Unit)
            hides.await()

            assertTrue(store.now.hideOnLockScreen)
            assertTrue(privacy().hideOnLockScreen)
        }

    @Test
    fun twoChangesAtOnceEndInAFileOfBoth() =
        runBlocking {
            store.now = SHOWS
            keeper.refresh()
            val gate = CompletableDeferred<Unit>()
            val isSaving = CompletableDeferred<Unit>()
            var saves = 0
            store.onUpdate = {
                if (++saves == 1) {
                    isSaving.complete(Unit)
                    gate.await()
                }
            }

            val first = async { settings.update { it.copy(hideOnLockScreen = true) } }
            val second = async { settings.update { it.copy(copyButtonInAlerts = false) } }
            // The file is written on another thread first.
            isSaving.await()
            repeat(20) { yield() }
            assertEquals("the second waits", 1, saves)
            gate.complete(Unit)
            first.await()
            second.await()

            assertEquals(AlertPrivacy(false, true, true, true, false), privacy())
        }
}
