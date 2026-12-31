package com.itoolverse.sabsorted.data.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val GARBAGE = byteArrayOf(1, 2, 3, 4, 5, 6, 7)

/** What the two preference files tell the keeper of the alert's file. */
class ReplacedForAlertsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var sims = 0
    private var resets = 0

    private val phoneStateFile by lazy { folder.root.resolve("phone_state.preferences_pb") }
    private val settingsFile by lazy { folder.root.resolve("settings.preferences_pb") }
    private val damaged by lazy { folder.root.resolve("damaged") }
    private val phoneState by lazy { PhoneStateStore(phoneStateFile, damaged, scope, onAlertsChanged = { sims++ }) }
    private val settings by lazy {
        SettingsStore(settingsFile, damaged, phoneState, scope, onReset = { resets++ })
    }

    @After
    fun close() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    @Test
    fun `a change of a SIM's country is told once it is saved, and no other change`() =
        runBlocking<Unit> {
            phoneState.update { it.copy(lastSeenMs = 5, appLock = true) }
            assertEquals(0, sims)

            phoneState.update { it.copy(simCountries = mapOf(1 to "GB")) }
            assertEquals(1, sims)

            phoneState.update { it.copy(simCountries = mapOf(1 to "GB")) }
            assertEquals(1, sims)

            phoneState.update { it.copy(simCountries = emptyMap()) }
            assertEquals(2, sims)
        }

    @Test
    fun `a damaged phone state that is replaced is told, as app lock is then on`() =
        runBlocking<Unit> {
            phoneStateFile.writeBytes(GARBAGE)

            phoneState.state.first()

            assertEquals(1, sims)
        }

    @Test
    fun `settings replaced for damage are told, and healthy ones are not`() =
        runBlocking<Unit> {
            settings.update { it.copy(showTags = false) }
            assertEquals(0, resets)
        }

    // As on a full disk: the replacement is not written, so the damage is found again at each read, and whoever
    // is told reads these files.
    @Test
    fun `a damaged phone state that cannot be replaced is told once, not at each read`() =
        runBlocking<Unit> {
            // The copy of the damaged file has its own folder to go to; nothing can be written beside the file.
            val closed = folder.newFolder("closed")
            val path = closed.resolve("phone_state.preferences_pb")
            path.writeBytes(GARBAGE)
            damaged.mkdirs()
            assertTrue(closed.setWritable(false))
            val store = PhoneStateStore(path, damaged, scope, onAlertsChanged = { sims++ })

            repeat(3) { assertThrows(PhoneStateUnavailable::class.java) { runBlocking { store.state.first() } } }

            closed.setWritable(true)
            assertEquals(1, sims)
        }

    @Test
    fun `nothing is told of a reset that could not be noted`() =
        runBlocking<Unit> {
            phoneStateFile.mkdirs()
            settingsFile.writeBytes(GARBAGE)

            assertThrows(SettingsUnavailable::class.java) { runBlocking { settings.settings.first() } }

            assertEquals(0, resets)
        }

    @Test
    fun `settings replaced for damage are told once`() =
        runBlocking<Unit> {
            settingsFile.writeBytes(GARBAGE)

            settings.settings.first()

            assertEquals(1, resets)
        }
}
