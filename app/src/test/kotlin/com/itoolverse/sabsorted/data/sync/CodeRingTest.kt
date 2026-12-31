package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.StoredMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

private const val DAY = 24 * 60 * 60 * 1_000L
private const val NOW_MS = 1_800_000_000_000L

class CodeRingTest {
    private fun rings(
        message: StoredMessage,
        floorMs: Long? = null,
    ) = runBlocking { CodeRing({ floorMs }, clock = { NOW_MS }).mayStillRing(message) }

    @Test
    fun oneOlderThanADayNoLongerRings() {
        assertEquals(true, rings(storedSms(dateMs = NOW_MS - DAY)))
        assertEquals(false, rings(storedSms(dateMs = NOW_MS - DAY - 1)))
    }

    // A picture message keeps whole seconds, and arrived as the floor was set within that second.
    @Test
    fun theFloorIsCutToTheSecondForAPictureMessageOnly() {
        val floor = NOW_MS - 1_000 + 700

        assertEquals(true, rings(storedMms(dateMs = NOW_MS - 1_000), floor))
        assertEquals(false, rings(storedSms(dateMs = NOW_MS - 1_000), floor))
    }
}
