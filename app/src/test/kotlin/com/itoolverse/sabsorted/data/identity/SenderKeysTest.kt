// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderKeysTest {
    private val keys = KeyMaker(FakePhone(), OwnNumbers(listOf("+915550000009")))

    private fun value(
        sender: String,
        country: String? = "IN",
    ) = checkNotNull(keys.senderKey(sender, country)).value

    private fun chat(sender: String?) = keys.chatKey(storedSms(address = sender), "IN")

    @Test
    fun twoCountriesWithTheSameLastTenDigitsStayApart() {
        assertFalse(value(phoneSender(1)) == value("+445550000001"))
        assertFalse(chat(phoneSender(1)) == chat("+445550000001"))
    }

    @Test
    fun aNumberWithoutACountryCodeGetsTheOneOfTheCountry() {
        assertTrue("India", value("5550000001", "IN") == value(phoneSender(1)))
        assertTrue("britain", value("555 000-0001", "GB") == "PHONE_NUMBER:+445550000001")
    }

    @Test
    fun noCountryAssumesIndiaOnlyForANumberWithoutAPlus() {
        val bare = checkNotNull(keys.senderKey("5550000001", null))
        assertTrue("bare number: value", bare.value == value(phoneSender(1)))
        assertTrue("bare number: assumed", bare.assumed)
        assertFalse("country known", checkNotNull(keys.senderKey("5550000001", "IN")).assumed)
        assertFalse("with plus", checkNotNull(keys.senderKey(foreignSender(1), null)).assumed)
        assertFalse("header", checkNotNull(keys.senderKey(businessSender("650001", null), null)).assumed)
    }

    @Test
    fun aNumberNotValidForTheCountryStaysAsItIs() {
        val key = checkNotNull(keys.senderKey("555000000123", null))

        assertTrue(key.value == "PHONE_NUMBER:555000000123")
        assertFalse(key.assumed)
    }

    @Test
    fun aShortCodeGetsNoCountry() {
        assertTrue(value("650001") == "SHORT_CODE:650001")
    }

    @Test
    fun aHeaderKeyCrossesOperatorsAndAChatKeyDoesNot() {
        val one = businessSender("DEMOCO", SenderType.TRANSACTIONAL, prefix = "AX")
        val operator = businessSender("DEMOCO", SenderType.TRANSACTIONAL, prefix = "BZ")
        val ending = businessSender("DEMOCO", SenderType.PROMOTIONAL, prefix = "AX")

        assertTrue("operator: sender", value(one) == value(operator))
        assertFalse("operator: chat", chat(one) == chat(operator))
        assertFalse("ending: sender", value(one) == value(ending))
        assertFalse("ending: chat", chat(one) == chat(ending))
        assertTrue("header kept whole", chat(" ax-DemoCo-t ") == "BUSINESS_HEADER:AX-DEMOCO-T")
    }

    @Test
    fun aBusinessCodeDiffersFromTheShortCode() {
        assertFalse(value("AX-650001") == value("650001"))
        assertFalse(chat("AX-650001") == chat("650001"))
    }

    @Test
    fun anEmptyOrInvisibleSenderHasNoKeyAndSharesOneChat() {
        listOf(null, "", "   ", "\u200E\u200F").forEach {
            assertNull(keys.senderKey(it, "IN"))
            assertEquals(UNKNOWN_CHAT, chat(it))
        }
        assertEquals("UNKNOWN_SENDER", UNKNOWN_CHAT)
    }

    @Test
    fun aPictureChatIsAllOtherPartiesSortedInAnyOrderAndDirection() {
        val received =
            storedMms(
                parties =
                    listOf(
                        Party(PartyRole.FROM, phoneSender(2)),
                        Party(PartyRole.TO, "5550000009"),
                        Party(PartyRole.CC, phoneSender(1)),
                    ),
            )
        val sent =
            storedMms(
                box = MessageBox.SENT,
                parties =
                    listOf(
                        Party(PartyRole.FROM, "insert-address-token"),
                        Party(PartyRole.TO, "5550000001"),
                        Party(PartyRole.TO, phoneSender(2)),
                        Party(PartyRole.BCC, phoneSender(2)),
                    ),
            )
        val expected = "PHONE_NUMBER:+915550000001\nPHONE_NUMBER:+915550000002"

        assertTrue("received", keys.chatKey(received, "IN") == expected)
        assertTrue("sent", keys.chatKey(sent, "IN") == expected)
        assertTrue(isGroupChat(expected))
        assertFalse(isGroupChat(chat(phoneSender(1))))
    }

    @Test
    fun theSendingPhoneIsNotAPartyEvenWhenItsNumberIsUnknown() {
        val sent =
            storedMms(
                box = MessageBox.SENT,
                parties = listOf(Party(PartyRole.FROM, phoneSender(8)), Party(PartyRole.TO, phoneSender(1))),
            )

        assertTrue(keys.chatKey(sent, "IN") == chat(phoneSender(1)))
    }

    @Test
    fun aPictureMessageToOneselfKeepsItsOwnChat() {
        val own = "+915550000009"
        val toSelf = storedMms(parties = listOf(Party(PartyRole.FROM, own), Party(PartyRole.TO, own)))

        assertTrue(keys.chatKey(toSelf, "IN") == chat(own))
    }

    private val foreignTwin = "+445550000009"

    private fun received(vararg parties: Party) = keys.chatKey(storedMms(parties = parties.toList()), "IN")

    @Test
    fun aForeignSenderThatEndsLikeTheOwnNumberStaysInTheChat() {
        val own = Party(PartyRole.TO, "+915550000009")
        val from = Party(PartyRole.FROM, foreignTwin)

        val group = received(from, own, Party(PartyRole.TO, phoneSender(2)))

        assertTrue("group", group == "PHONE_NUMBER:+445550000009\nPHONE_NUMBER:+915550000002")
        assertTrue("one to one", received(from, own) == "PHONE_NUMBER:+445550000009")
    }

    @Test
    fun aForeignMemberThatEndsLikeTheOwnNumberStaysInTheChat() {
        listOf(PartyRole.TO, PartyRole.CC).forEach {
            val key = received(Party(PartyRole.FROM, phoneSender(2)), Party(it, foreignTwin))

            assertTrue("member", key == "PHONE_NUMBER:+445550000009\nPHONE_NUMBER:+915550000002")
        }
    }

    @Test
    fun anSmsToOneselfKeepsItsOwnChat() {
        assertFalse(chat("+915550000009") == UNKNOWN_CHAT)
    }

    @Test
    fun lastTenReadsOnlyPhoneNumbers() {
        assertTrue(lastTen("+91 (555) 000-0001") == "5550000001")
        assertTrue(lastTen("650001") == "650001")
        assertNull(lastTen("AX-650001"))
        assertNull(lastTen("+-()"))
        assertNull(lastTen(""))
    }

    @Test
    fun aKeyDoesNotShowItself() {
        assertEquals("SenderKey(content hidden)", keys.senderKey(phoneSender(1), "IN").toString())
    }
}
