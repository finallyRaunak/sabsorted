package com.itoolverse.sabsorted.messaging.mms

import org.junit.Assert.assertEquals
import org.junit.Test

private const val OWN = "+15550000009"
private const val OWN_AS_DIALLED = "5550000009"
private const val OTHER_SIM_NUMBER = "+15550000008"

class GroupSendTest {
    @Suppress("LongParameterList") // Each is one thing a case changes.
    private fun plan(
        vararg to: String = arrayOf(ASHA, RAVI),
        hasFiles: Boolean = false,
        asGroup: Boolean = true,
        limits: PictureLimits = PictureLimits(),
        own: Map<Int, String>? = mapOf(1 to OWN),
        confirmed: Boolean = false,
    ): String =
        when (val plan = planSend(Asked(to.toList(), hasFiles, asGroup, 1, confirmed), limits, own)) {
            is SendPlan.Picture -> "picture " + plan.to.joinToString()
            is SendPlan.Sms -> "sms " + plan.to.joinToString()
            is SendPlan.Refused -> plan.reason.toString()
        }

    @Test
    fun oneMessageToAllWithoutThisPhone() {
        assertEquals("picture $ASHA, $RAVI", plan(ASHA, OWN, RAVI, ASHA))
        assertEquals("picture $ASHA, $RAVI", plan(ASHA, RAVI, OWN_AS_DIALLED))
        assertEquals(
            "picture $ASHA, $RAVI",
            plan(
                ASHA,
                RAVI,
                OTHER_SIM_NUMBER,
                own =
                    mapOf(
                        1 to OWN,
                        2 to OTHER_SIM_NUMBER,
                    ),
            ),
        )
    }

    @Test
    fun oneLeftWithNothingAttachedIsAnSms() {
        assertEquals("sms $ASHA", plan(ASHA))
        assertEquals("sms $ASHA", plan(ASHA, OWN))
        assertEquals("picture $ASHA", plan(ASHA, OWN, hasFiles = true))
        assertEquals("NoRecipient", plan(to = emptyArray()))
    }

    @Test
    fun aNumberThatIsNotKnownOrNotToBeToldIsAskedAbout() {
        assertEquals("OwnNumberUnknown", plan(own = null))
        assertEquals("OwnNumberUnknown", plan(own = mapOf(2 to OWN)))
        assertEquals("OwnNumberUnclear", plan(ASHA, OWN, OWN_AS_DIALLED))
        assertEquals("picture $ASHA, $RAVI", plan(own = null, confirmed = true))
    }

    @Test
    fun separateSmsIsTheBatchAndCannotCarryFiles() {
        assertEquals("sms $ASHA, $RAVI", plan(asGroup = false))
        assertEquals("SeparateWithFiles", plan(asGroup = false, hasFiles = true))
    }

    @Test
    fun separateSmsLeavesOutThisPhone() {
        assertEquals("sms $ASHA, $RAVI", plan(ASHA, OWN, RAVI, asGroup = false))
        assertEquals("sms $ASHA, $RAVI", plan(ASHA, RAVI, OWN_AS_DIALLED, asGroup = false))
        assertEquals("sms $ASHA", plan(ASHA, OWN, asGroup = false))
        // Written to oneself on purpose.
        assertEquals("sms $OWN", plan(OWN, asGroup = false))
        val both = mapOf(1 to OWN, 2 to OTHER_SIM_NUMBER)
        assertEquals("sms $OWN, $OTHER_SIM_NUMBER", plan(OWN, OTHER_SIM_NUMBER, asGroup = false, own = both))
    }

    // It never needed this phone's number; only two members who could both be this phone are asked about.
    @Test
    fun separateSmsGoesWithoutTheOwnNumber() {
        assertEquals("sms $ASHA, $OWN", plan(ASHA, OWN, asGroup = false, own = null))
        assertEquals("sms $ASHA, $OWN", plan(ASHA, OWN, asGroup = false, own = mapOf(2 to "")))
        assertEquals("OwnNumberUnclear", plan(ASHA, OWN, OWN_AS_DIALLED, asGroup = false))
        assertEquals(
            "sms $ASHA, $OWN, $OWN_AS_DIALLED",
            plan(ASHA, OWN, OWN_AS_DIALLED, asGroup = false, confirmed = true),
        )
    }

    @Test
    fun whatTheNetworkDoesNotTakeIsRefused() {
        assertEquals("NoGroupMessages", plan(limits = PictureLimits(isGroupAllowed = false)))
        assertEquals("NoPictureMessages", plan(limits = PictureLimits(isEnabled = false)))
        assertEquals("TooManyPeople(limit=1)", plan(limits = PictureLimits(maxRecipients = 1)))
        // One person is not a group.
        assertEquals("picture $ASHA", plan(ASHA, hasFiles = true, limits = PictureLimits(isGroupAllowed = false)))
    }
}
