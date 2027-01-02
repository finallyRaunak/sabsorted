package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
