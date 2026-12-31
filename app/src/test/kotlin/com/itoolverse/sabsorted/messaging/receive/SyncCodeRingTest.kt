package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.fake.storedSms
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncCodeRingTest {
    private val world = CheckWorld()
    private val ring = syncCodeRing({ world.floor }, { world.store }, world.phoneState, OWN_PACKAGE) { NOW }

    private fun mayRing(
        creator: String,
        at: Long = NOW - 1_000,
    ): Boolean {
        val ref = world.sms(body = OTP, at = at, creator = creator)
        return runBlocking { ring.mayStillRing(storedSms(id = ref.id, body = OTP, dateMs = at)) }
    }

    @Test
    fun itGoesByTheFloorAndByWhoSavedTheMessageWhereThatIsKnownToWork() {
        world.floor.value = NOW - HOUR_MS

        assertEquals(true, mayRing("other.app"))
        world.set { copy(isSmsCreatorTrusted = true) }
        assertEquals(false, mayRing("other.app"))
        assertEquals(true, mayRing(OWN_PACKAGE))
        assertEquals(false, mayRing(OWN_PACKAGE, at = NOW - 2 * HOUR_MS))
    }
}
