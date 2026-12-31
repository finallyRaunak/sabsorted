package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.fake.FakeAlertFloor
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR
private const val OWN = "com.itoolverse.sabsorted"

class FloorKeeperTest {
    private val phone = FakePhoneState()
    private val store = FakeReceiveStore()
    private var now = NOW
    private val floor = FakeAlertFloor { now }
    private var ready = true

    private fun keep() =
        runBlocking {
            val access =
                object : SmsAccess {
                    override fun isReady() = ready
                }
            FloorKeeper({ floor }, { store }, phone, access, OWN) { now }.keep()
        }

    private fun state() = runBlocking { phone.state.first() }

    private fun set(change: PhoneState.() -> PhoneState) = runBlocking { phone.update { it.change() } }

    private fun unseen(
        at: Long,
        creator: String = OWN,
    ) = store.android.addSms("address" to SENDER, "body" to "hi", "date" to at, "creator" to creator)

    @Test
    fun theFirstTimeAsSmsAppSetsItToNow() {
        keep()

        assertEquals(NOW, floor.value)
        assertTrue(state().hadRole)
        assertEquals(NOW, state().alertFloorMs)
    }

    @Test
    fun theFirstTimeItIsNeverLaterThanAMessageOfOurs() {
        unseen(NOW - HOUR)
        unseen(NOW - 2 * HOUR, creator = "other.app")

        keep()

        assertEquals(NOW - HOUR, floor.value)
    }

    @Test
    fun aLostFloorAfterTheFirstTimeIsTheStartOfTheWindow() {
        set { copy(hadRole = true) }

        keep()

        assertEquals(NOW - DAY, floor.value)
    }

    @Test
    fun aMissingFloorTakesTheCopy() {
        set { copy(hadRole = true, alertFloorMs = NOW - 5 * HOUR) }

        keep()

        assertEquals(NOW - 5 * HOUR, floor.value)
    }

    @Test
    fun whenItCannotBeToldToBeTheFirstTimeItIsTheStartOfTheWindow() {
        set { copy(phoneStateWasReset = true) }

        keep()

        assertEquals(NOW - DAY, floor.value)
    }

    @Test
    fun regainingTheRoleChangesNoFloor() {
        floor.value = NOW - 3 * HOUR
        set { copy(hadRole = true, alertFloorMs = NOW - 3 * HOUR) }

        keep()

        assertEquals(NOW - 3 * HOUR, floor.value)
    }

    @Test
    fun theCopyFollowsTheFile() {
        floor.value = NOW - 7 * HOUR
        set { copy(hadRole = true, alertFloorMs = NOW) }

        keep()

        assertEquals(NOW - 7 * HOUR, state().alertFloorMs)
    }

    @Test
    fun aFloorLaterThanNowComesDownButNotPastAMessageOfOurs() {
        floor.value = NOW + 5 * HOUR
        set { copy(hadRole = true, isSmsCreatorTrusted = true) }
        unseen(NOW - HOUR)
        unseen(NOW - 2 * HOUR, creator = "other.app")

        keep()

        assertEquals(NOW - HOUR, floor.value)
    }

    @Test
    fun aFloorLaterThanNowIsSetToNow() {
        floor.value = NOW + 5 * HOUR

        keep()

        assertEquals(NOW, floor.value)
    }

    @Test
    fun withoutTheRoleNothingIsWritten() {
        ready = false

        keep()

        assertNull(floor.value)
        assertEquals(false, state().hadRole)
    }

    @Test
    fun atATrueFirstTimeWithAStoreThatCannotBeReadTheNextRunDecides() {
        store.android.failsSmsQueries = true

        keep()

        assertNull(floor.value)
        assertEquals(false, state().hadRole)

        store.android.failsSmsQueries = false
        unseen(NOW - 3 * HOUR, creator = "other.app")
        keep()

        assertEquals(NOW, floor.value)
    }

    @Test
    fun afterTheFirstTimeAStoreThatCannotBeReadGivesTheStartOfTheWindow() {
        set { copy(hadRole = true) }
        store.android.failsSmsQueries = true

        keep()

        assertEquals(NOW - DAY, floor.value)
    }

    @Test
    fun aFloorLaterThanNowStaysWhileTheStoreCannotBeRead() {
        floor.value = NOW + HOUR
        store.android.failsSmsQueries = true

        keep()

        assertEquals(NOW + HOUR, floor.value)
    }
}
