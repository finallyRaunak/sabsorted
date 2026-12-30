package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.AlertContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Held messages that were never alerted, and held alerts whose message has moved on. */
class MissedHeldTest {
    private val world = CheckWorld()

    @Test
    fun aHeldFileNeverAlertedRingsUnderItsOwnTagOnce() {
        val id = world.heldSms(at = NOW - 50 * HOUR_MS)

        world.missed()
        world.missed()

        assertEquals(listOf("HELD:$id"), world.alerts.sounds)
        assertTrue(
            world.held
                .list()
                .single()
                .isAlerted,
        )
    }

    @Test
    fun whatIsAlertedStoredOrACopyIsLeftAlone() {
        world.held.markAlerted(world.heldSms(), true)
        world.held.markStored(world.heldSms())
        world.held.hold(HeldMessage.RawSms(listOf(byteArrayOf(1)), "3gpp", 1, NOW, isCopy = true))

        world.missed()

        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun aPictureNoticeAndAnUnreadableMessageSayWhatTheyAre() {
        world.held.hold(HeldMessage.Notice(byteArrayOf(1), isReadable = true, subId = 1, arrivedAtMs = NOW - 3))
        world.held.hold(HeldMessage.RawSms(listOf(byteArrayOf(1)), "3gpp", 1, NOW - 2))

        world.missed()

        assertEquals(
            listOf(AlertContent.PICTURE_WAITING, AlertContent.UNREADABLE),
            world.alerts.posted.map { it.content },
        )
    }

    @Test
    fun aHeldAlertWhoseFileIsGoneIsCancelled() {
        val gone = world.heldSms()
        val kept = world.heldSms()
        world.missed()
        world.held.delete(gone)

        world.missed()

        assertEquals(setOf("HELD:$kept"), world.alerts.listed)
    }

    @Test
    fun noHeldAlertIsCancelledWhileNotAllThatIsHeldCanBeSeen() {
        val id = world.heldSms()
        world.missed()
        world.held.delete(id)
        world.held.isWhole = false

        world.missed()

        assertEquals(setOf("HELD:$id"), world.alerts.listed)
    }
}
