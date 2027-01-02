package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val stores by lazy { TestStores(temporary.root) }

    @After
    fun close() = stores.close()

    private fun read() = runBlocking { stores.settings.settings.first() }

    private fun update(change: (AppSettings) -> AppSettings) = runBlocking { stores.settings.update(change) }

    @Test
    fun `with no file the defaults are read and nothing is reported as reset`() {
        assertEquals(AppSettings(), read())
        assertFalse(runBlocking { stores.phoneState.state.first() }.settingsWereReset)
        assertFalse(stores.damaged.exists())
    }

    private fun damageSettings() {
        stores.close()
        stores.settingsFile.writeText("made-up damage")
        stores.restart()
    }

    private fun isNotedOff() = runBlocking { stores.phoneState.state.first() }.isBackupSwitchedOff

    @Test
    fun `backup that was switched off stays off when the settings are damaged`() {
        update { it.copy(weeklyBackup = false, theme = Theme.DARK) }

        damageSettings()

        assertEquals(AppSettings(weeklyBackup = false), read())
        stores.restart()
        assertFalse(read().weeklyBackup)
    }

    @Test
    fun `backup that was switched on again is not held off after damage`() {
        update { it.copy(weeklyBackup = false) }
        assertTrue(isNotedOff())
        update { it.copy(weeklyBackup = true) }
        update { it.copy(theme = Theme.DARK) }

        damageSettings()

        assertEquals(AppSettings(), read())
        assertFalse(isNotedOff())
    }

    // A store over a phone state of the test's own, whose saves can fail or wait.
    private fun withPhone(
        phone: PhoneStateRepository,
        test: suspend CoroutineScope.(SettingsStore) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            test(SettingsStore(temporary.root.resolve("own.preferences_pb"), stores.damaged, phone, scope))
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private suspend fun PhoneStateRepository.isOffNoted() = state.first().isBackupSwitchedOff

    @Test
    fun `a switch noted late is noted by the next save, and the save itself is not failed`() {
        val phone = FakePhoneState()
        withPhone(phone) { store ->
            phone.writable = false
            assertTrue(store.update { it.copy(weeklyBackup = false) })
            assertFalse(phone.isOffNoted())
            phone.writable = true

            assertTrue(store.update { it.copy(theme = Theme.DARK) })

            assertTrue(phone.isOffNoted())
        }
    }

    @Test
    fun `two saves that cross leave the switch and its note agreeing`() {
        val inner = FakePhoneState()
        val release = CompletableDeferred<Unit>()
        var held: CompletableDeferred<Unit>? = null
        val phone =
            object : PhoneStateRepository by inner {
                override suspend fun update(change: (PhoneState) -> PhoneState): Boolean {
                    held?.also {
                        held = null
                        it.complete(Unit)
                        release.await()
                    }
                    return inner.update(change)
                }
            }
        withPhone(phone) { store ->
            store.update { it.copy(weeklyBackup = false) }
            val reached = CompletableDeferred<Unit>().also { held = it }
            val on = async { store.update { it.copy(weeklyBackup = true) } }
            reached.await()
            val off = async { store.update { it.copy(weeklyBackup = false) } }
            withTimeoutOrNull(500) { off.await() }

            release.complete(Unit)
            on.await()
            off.await()

            assertFalse(store.settings.first().weeklyBackup)
            assertTrue(inner.isOffNoted())
        }
    }

    @Test
    fun `every setting survives a restart`() {
        val chosen =
            AppSettings(
                theme = Theme.DARK,
                colour = Colour.ROSE,
                language = Language.HINDI,
                swipeRight = SwipeAction.DELETE,
                swipeLeft = SwipeAction.NOTHING,
                categoryOrder = listOf(Category.OTP, Category.OFFERS, Category.ORDERS, Category.MONEY, Category.PEOPLE),
                hiddenCategories = setOf(Category.OFFERS),
                showTags = false,
                copyCodesAutomatically = true,
                copyCodesWhileLocked = true,
                copyButtonInAlerts = false,
                deleteOldCodes = true,
                lockCodeList = true,
                undoTime = UndoTime.SECONDS_10,
                deliveryReports = true,
                signatureOn = true,
                signature = Signature("made-up words"),
                newChatSim = NewChatSim.ASK,
                soundWhenSent = true,
                downloadPictures = false,
                downloadWhileRoaming = true,
                groupSending = GroupSending.SEPARATE_SMS,
                pictureSizeLimitKb = 300,
                binLimit = BinLimit.NEVER,
                lockAfter = LockAfter.FIVE_MINUTES,
                hideOnLockScreen = false,
                blockScreenshots = true,
                hideAmounts = true,
                weeklyBackup = false,
                backupCopyReminder = false,
            )

        assertTrue(update { chosen })
        stores.restart()

        assertEquals(chosen, read())
    }

    @Test
    fun `every choice of the time to undo a send is kept, and it is off until chosen`() {
        assertEquals(listOf(0, 3, 5, 10), UndoTime.entries.map { it.seconds })
        assertEquals(UndoTime.OFF, read().undoTime)

        for (choice in UndoTime.entries.reversed()) {
            assertTrue(update { it.copy(undoTime = choice) })
            stores.restart()
            assertEquals(choice, read().undoTime)
        }
    }

    @Test
    fun `a size limit set back to the network's is forgotten`() {
        update { it.copy(pictureSizeLimitKb = 300) }
        update { it.copy(pictureSizeLimitKb = null) }
        stores.restart()

        assertEquals(null, read().pictureSizeLimitKb)
    }

    @Test
    fun `an unknown key is kept when a setting is written`() {
        stores.writeRaw(stores.settingsFile) { it[stringPreferencesKey("from_later")] = "kept" }

        update { it.copy(theme = Theme.DARK) }

        assertEquals("kept", stores.readRaw(stores.settingsFile)["from_later"])
    }

    @Test
    fun `an unknown value reads as the default and stays until that setting is changed`() {
        stores.writeRaw(stores.settingsFile) {
            it[stringPreferencesKey("theme")] = "BLACK"
            it[intPreferencesKey("colour")] = 3
        }

        assertEquals(Theme.SYSTEM, read().theme)
        assertEquals(Colour.BLUE, read().colour)

        update { it.copy(showTags = false) }
        val raw = stores.readRaw(stores.settingsFile)
        assertEquals("BLACK", raw["theme"])
        assertEquals(3, raw["colour"])

        update { it.copy(theme = Theme.LIGHT) }
        assertEquals("LIGHT", stores.readRaw(stores.settingsFile)["theme"])
    }

    @Test
    fun `a category missing from the stored order comes back at its default place`() {
        stores.writeRaw(stores.settingsFile) { it[stringPreferencesKey("category_order")] = "OTP,MONEY" }

        assertEquals(
            listOf(Category.PEOPLE, Category.OTP, Category.ORDERS, Category.OFFERS, Category.MONEY),
            read().categoryOrder,
        )
    }

    @Test
    fun `general messages have no tab to order or hide`() {
        update { it.copy(categoryOrder = listOf(Category.GENERAL), hiddenCategories = setOf(Category.GENERAL)) }

        assertEquals(AppSettings().categoryOrder, read().categoryOrder)
        assertEquals(emptySet<Category>(), read().hiddenCategories)
    }

    @Test
    fun `categories of a later version are kept when the order or the hidden ones change`() {
        stores.writeRaw(stores.settingsFile) {
            it[stringPreferencesKey("category_order")] = "TRAVEL,OTP"
            it[stringSetPreferencesKey("hidden_categories")] = setOf("TRAVEL")
        }

        update {
            it.copy(categoryOrder = it.categoryOrder.reversed(), hiddenCategories = setOf(Category.OTP))
        }

        val raw = stores.readRaw(stores.settingsFile)
        assertTrue((raw["category_order"] as String).split(",").contains("TRAVEL"))
        assertEquals(setOf("OTP", "TRAVEL"), raw["hidden_categories"])
    }
}
