package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.itoolverse.sabsorted.backup.run.settingsOf
import com.itoolverse.sabsorted.backup.run.settingsValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val AT_ONCE = 50

class PhoneStateStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val stores by lazy { TestStores(temporary.root) }

    @After
    fun close() = stores.close()

    private fun read() = runBlocking { stores.phoneState.state.first() }

    private fun update(change: (PhoneState) -> PhoneState) = runBlocking { stores.phoneState.update(change) }

    @Test
    fun `everything survives a restart, searches in their order`() {
        assertTrue(
            update {
                PhoneState(
                    simCountries = mapOf(1 to "IN", 2 to "AE"),
                    ownNumbers = mapOf(1 to "+910000000001", 7 to "+910000000002"),
                    earlierOwnNumbers = setOf(setOf("+910000000003"), setOf("+910000000003", "+910000000004")),
                    ownNumbersUnfinished = true,
                    recentSearches = listOf("zebra", "two\nlines", "apple"),
                    confirmedBinLimit = BinLimit.DAYS_90,
                    purgeSuspended = true,
                    settingsWereReset = true,
                    phoneStateWasReset = true,
                    userDataSetAsideAt = 11,
                    lastSeenMs = 12,
                    appLock = true,
                    usageConsent = UsageConsent.REFUSED,
                    alertFloorMs = 13,
                    hadRole = true,
                    isSmsCreatorTrusted = true,
                    isMmsCreatorTrusted = false,
                    clockStep = ClockStep(1, 2, 3, 4, 5, 6),
                    restoreSuspendsPurge = true,
                    forwardStepsMs = 14,
                )
            },
        )
        stores.restart()

        val state = read()
        assertTrue(state.restoreSuspendsPurge)
        assertEquals(mapOf(1 to "IN", 2 to "AE"), state.simCountries)
        assertEquals(mapOf(1 to "+910000000001", 7 to "+910000000002"), state.ownNumbers)
        assertEquals(
            setOf(setOf("+910000000003"), setOf("+910000000003", "+910000000004")),
            state.earlierOwnNumbers,
        )
        assertEquals(true, state.ownNumbersUnfinished)
        assertEquals(listOf("zebra", "two\nlines", "apple"), state.recentSearches)
        assertEquals(BinLimit.DAYS_90, state.confirmedBinLimit)
        assertTrue(state.purgeSuspended)
        assertTrue(state.settingsWereReset)
        assertTrue(state.phoneStateWasReset)
        assertEquals(11L, state.userDataSetAsideAt)
        assertEquals(12L, state.lastSeenMs)
        assertTrue(state.appLock)
        assertEquals(UsageConsent.REFUSED, state.usageConsent)
        assertEquals(13L, state.alertFloorMs)
        assertTrue(state.hadRole)
        assertEquals(true, state.isSmsCreatorTrusted)
        assertEquals(false, state.isMmsCreatorTrusted)
        assertEquals(ClockStep(1, 2, 3, 4, 5, 6), state.clockStep)
        assertEquals(14L, state.forwardStepsMs)
    }

    // A backup holds the settings by their names, and a restore takes those names only.
    @Test
    fun `the sum of the clock's steps is the phone's alone, in no backup and set by none`() {
        update { it.copy(forwardStepsMs = 14, lastSeenMs = 12) }
        val ofPhone = stores.readRaw(stores.phoneStateFile).keys
        assertTrue("forward_steps_ms" in ofPhone)

        val ofFile = settingsValues(AppSettings())

        assertTrue(ofFile.keys.none { it in ofPhone })
        assertEquals(AppSettings(), settingsOf(mapOf("forward_steps_ms" to "14")))
    }

    @Test
    fun `updates made at once are all kept`() {
        runBlocking {
            repeat(AT_ONCE) {
                launch(Dispatchers.Default) {
                    stores.phoneState.update { it.copy(lastSeenMs = (it.lastSeenMs ?: 0) + 1) }
                }
            }
        }

        assertEquals(AT_ONCE.toLong(), read().lastSeenMs)
    }

    @Test
    fun `cleared values are forgotten`() {
        update { it.copy(recentSearches = listOf("lamp"), confirmedBinLimit = BinLimit.NEVER, lastSeenMs = 4) }
        update { it.copy(recentSearches = emptyList(), confirmedBinLimit = null, lastSeenMs = null) }
        stores.restart()

        assertEquals(emptyList<String>(), read().recentSearches)
        assertNull(read().confirmedBinLimit)
        assertNull(read().lastSeenMs)
    }

    @Test
    fun `unknown keys and values are kept while other things are written`() {
        stores.writeRaw(stores.phoneStateFile) {
            it[stringPreferencesKey("from_later")] = "kept"
            it[stringPreferencesKey("confirmed_bin_limit")] = "DAYS_365"
            it[stringSetPreferencesKey("sim_countries")] = setOf("1=IN", "odd")
        }

        assertNull(read().confirmedBinLimit)
        assertEquals(mapOf(1 to "IN"), read().simCountries)
        update { it.copy(lastSeenMs = 1) }

        val raw = stores.readRaw(stores.phoneStateFile)
        assertEquals("kept", raw["from_later"])
        assertEquals("DAYS_365", raw["confirmed_bin_limit"])
        assertEquals(setOf("1=IN", "odd"), raw["sim_countries"])
    }
}
