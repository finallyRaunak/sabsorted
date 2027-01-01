package com.itoolverse.sabsorted.backup.run

import androidx.work.WorkInfo
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.settings.SETTINGS_FIELDS
import com.itoolverse.sabsorted.data.settings.Signature
import com.itoolverse.sabsorted.data.settings.Theme
import com.itoolverse.sabsorted.parser.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class BackupBitsTest {
    @Test
    fun `a name is by local time and never one that is taken`() {
        val zone = ZoneOffset.ofHoursMinutes(5, 30)
        val first = backupName(START, zone, emptySet())

        assertEquals("sabsorted-backup-2027-01-15-1330.ssbak", first)
        assertEquals(
            "sabsorted-backup-2027-01-15-1330-3.ssbak",
            backupName(START, zone, setOf(first, "sabsorted-backup-2027-01-15-1330-2.ssbak")),
        )
    }

    @Test
    fun `both names of Documents are known, and no other folder is taken for it`() {
        assertTrue(isDocumentsRoot("home:"))
        assertTrue(isDocumentsRoot("primary:Documents"))
        assertFalse(isDocumentsRoot("primary:Documents/SabSorted"))
        assertFalse(isDocumentsRoot("1234-ABCD:Documents"))
    }

    @Test
    fun `every setting comes back from the file`() {
        val changed =
            AppSettings(
                theme = Theme.DARK,
                categoryOrder = AppSettings().categoryOrder.reversed(),
                hiddenCategories = setOf(Category.OFFERS, Category.OTP),
                showTags = false,
                signatureOn = true,
                signature = Signature("true"),
                pictureSizeLimitKb = 600,
                binLimit = BinLimit.NEVER,
                weeklyBackup = false,
            )

        assertEquals(changed, settingsOf(settingsValues(changed)))
        assertEquals(AppSettings(), settingsOf(settingsValues(AppSettings())))
        assertEquals(AppSettings(), settingsOf(mapOf("unknown_name" to "x", "theme" to "PINK")))
    }

    @Test
    fun `a job's time is up by Android's word, or by the clock where it gives none`() {
        assertTrue(isOutOfTime(WorkInfo.STOP_REASON_TIMEOUT, 1))
        assertFalse(isOutOfTime(WorkInfo.STOP_REASON_CONSTRAINT_CHARGING, 20 * 60_000L))
        assertTrue(isOutOfTime(null, 10 * 60_000L))
        assertFalse(isOutOfTime(null, 60_000L))
    }

    @Test
    fun `the weekly job waits for charging, idle and battery, and the daily one for battery alone`() {
        val weekly = weeklyRequest().workSpec.constraints
        val overdue = overdueRequest().workSpec.constraints

        assertTrue(weekly.requiresCharging() && weekly.requiresDeviceIdle() && weekly.requiresBatteryNotLow())
        assertTrue(overdue.requiresBatteryNotLow())
        assertFalse(overdue.requiresCharging() || overdue.requiresDeviceIdle())
        assertEquals(7L * DAY, weeklyRequest().workSpec.intervalDuration)
        assertEquals(DAY, overdueRequest().workSpec.intervalDuration)
    }

    @Test
    fun `a document that answers nothing is gone only when its folder lacks it`() {
        assertTrue(isGone("made-up/b") { listOf("made-up/a") })
        assertFalse(isGone("made-up/a") { listOf("made-up/a") })
        assertFalse(isGone("made-up/a") { null })
    }

    @Test
    fun `every setting the app keeps is written to a backup`() {
        val all =
            AppSettings(
                signature = Signature("made-up"),
                hiddenCategories = setOf(Category.PEOPLE),
                pictureSizeLimitKb = 1,
            )

        assertEquals(SETTINGS_FIELDS.size, settingsValues(all).size)
    }
}
