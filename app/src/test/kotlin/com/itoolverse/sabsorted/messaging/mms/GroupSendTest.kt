package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.NumberFormatter
import org.junit.Assert.assertEquals
import org.junit.Test

private const val OWN = "+15550000009"
private const val OWN_AS_DIALLED = "5550000009"
private const val OTHER_SIM_NUMBER = "+15550000008"

private const val US_LOCAL = "9175550100"
private const val US_FULL = "+19175550100"
private const val IN_FULL = "+919175550100"
private val US = mapOf(1 to "US")
private val IN = mapOf(1 to "IN")

/** Ten digits in local form are a number in either country, as the phone's own formatter has it. */
private val formatter =
    object : NumberFormatter {
        override fun toE164(
            number: String,
            countryIso: String,
        ): String? =
            // A made-up country whose local numbers read as the same digits with a plus.
            if (countryIso == "XX") {
                "+" + number.removePrefix("+")
            } else {
                mapOf("US" to "+1", "IN" to "+91")[countryIso]?.takeIf { number.length == 10 }?.plus(number)
            }
    }

class GroupSendTest {
    private fun planned(
        asked: Asked,
        limits: PictureLimits,
        own: Map<Int, String>?,
        countries: Map<Int, String>,
    ) = planSend(asked, limits, own, countries) { address, country -> personKey(formatter, address, country) }

    @Suppress("LongParameterList") // Each is one thing a case changes.
    private fun plan(
        vararg to: String = arrayOf(ASHA, RAVI),
        hasFiles: Boolean = false,
        asGroup: Boolean = true,
        limits: PictureLimits = PictureLimits(),
        own: Map<Int, String>? = mapOf(1 to OWN),
        confirmed: Boolean = false,
        countries: Map<Int, String> = US,
    ): String =
        when (val plan = planned(Asked(to.toList(), hasFiles, asGroup, 1, confirmed), limits, own, countries)) {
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
        assertEquals("OwnNumberUnclear", plan(ASHA, OWN, OWN_AS_DIALLED, countries = emptyMap()))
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
        val none = emptyMap<Int, String>()
        assertEquals("OwnNumberUnclear", plan(ASHA, OWN, OWN_AS_DIALLED, asGroup = false, countries = none))
        assertEquals(
            "sms $ASHA, $OWN, $OWN_AS_DIALLED",
            plan(ASHA, OWN, OWN_AS_DIALLED, asGroup = false, confirmed = true, countries = none),
        )
    }

    // The list planned for separate SMS, and for a group picture message.
    private fun both(
        countries: Map<Int, String>,
        vararg to: String,
    ): Pair<String, String> =
        plan(*to, asGroup = false, countries = countries) to plan(*to, hasFiles = true, countries = countries)

    private fun each(list: String) = "sms $list" to "picture $list"

    @Test
    fun aLocalNumberIsReadWithTheCountryOfTheSimThatSends() {
        assertEquals(each(US_FULL), both(US, US_LOCAL, US_FULL))
        assertEquals(each("$US_LOCAL, $IN_FULL"), both(US, US_LOCAL, IN_FULL))
        assertEquals(each(IN_FULL), both(IN, US_LOCAL, IN_FULL))
        assertEquals(each("$US_LOCAL, $US_FULL"), both(IN, US_LOCAL, US_FULL))
        // Only the SIM that the message goes out on counts.
        assertEquals(each("$US_LOCAL, $IN_FULL"), both(mapOf(1 to "US", 2 to "IN"), US_LOCAL, IN_FULL))
    }

    @Test
    fun withNoKnownCountryNothingIsMergedOnAnAssumedOne() {
        assertEquals(each("$US_LOCAL, $IN_FULL"), both(emptyMap(), US_LOCAL, IN_FULL))
        assertEquals(each("$US_LOCAL, $US_FULL"), both(emptyMap(), US_LOCAL, US_FULL))
    }

    @Test
    fun oneNumberWrittenTwoWaysIsOnePerson() {
        assertEquals(each("917-555-0100"), both(emptyMap(), "917-555-0100", "917 555 0100", US_LOCAL))
        assertEquals(each("+1 917-555-0100"), both(emptyMap(), "+1 917-555-0100", US_FULL))
    }

    @Test
    fun aShortNumberWithAndWithoutAPlusIsTwoPeopleUnlessTheCountrySaysOne() {
        assertEquals(each("6834002, +6834002"), both(emptyMap(), "6834002", "+6834002"))
        assertEquals(each("6834002, +6834002"), both(US, "6834002", "+6834002"))
        assertEquals(each("+6834002"), both(mapOf(1 to "XX"), "6834002", "+6834002"))
        assertEquals(each("57575"), both(US, "57575", "575-75"))
    }

    // One member looks like this phone and no country proves it either way.
    @Test
    fun aGroupAsksAboutAMemberThatMayBeThisPhone() {
        val none = emptyMap<Int, String>()
        assertEquals("OwnNumberUnclear", plan(ASHA, RAVI, OWN_AS_DIALLED, countries = none))
        assertEquals("OwnNumberUnclear", plan(ASHA, RAVI, US_FULL, own = mapOf(1 to US_LOCAL), countries = none))
        assertEquals(
            "picture $ASHA, $RAVI, $OWN_AS_DIALLED",
            plan(ASHA, RAVI, OWN_AS_DIALLED, confirmed = true, countries = none),
        )
        // Separate SMS goes to the list.
        assertEquals("sms $ASHA, $OWN_AS_DIALLED", plan(ASHA, OWN_AS_DIALLED, asGroup = false, countries = none))
        // Both in full and different: another person.
        assertEquals("picture $IN_FULL, $RAVI", plan(IN_FULL, RAVI, own = mapOf(1 to US_FULL), countries = none))
    }

    @Test
    fun aPersonOfAnotherCountryIsNotTakenForThisPhone() {
        val local = mapOf(1 to US_LOCAL)
        val separate = plan(IN_FULL, RAVI, asGroup = false, own = local)
        val group = plan(IN_FULL, RAVI, hasFiles = true, own = local)
        assertEquals(each("$IN_FULL, $RAVI"), separate to group)
        // This phone's other number is Indian; the same digits on a US SIM are somebody else.
        val two = mapOf(1 to OWN, 2 to IN_FULL)
        val countries = mapOf(1 to "US", 2 to "IN")
        assertEquals(
            "picture $US_LOCAL, $RAVI",
            plan(US_LOCAL, RAVI, IN_FULL, own = two, countries = countries),
        )
        assertEquals(
            "picture $US_LOCAL, $RAVI",
            plan(US_LOCAL, RAVI, own = mapOf(1 to OWN), countries = emptyMap()),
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
