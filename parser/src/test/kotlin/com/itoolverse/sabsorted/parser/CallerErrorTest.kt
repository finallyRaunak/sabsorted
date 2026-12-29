// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.sorting.ARRIVAL
import com.itoolverse.sabsorted.parser.sorting.PHONE
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What a caller may get wrong without hiding a code or a message. */
class CallerErrorTest {
    private fun message(body: String) = IncomingMessage(SERVICE, body, ARRIVAL, ZONE)

    private val code = "Your OTP is 338812"

    @Test
    fun `a quick check made from another message is ignored`() {
        val other = sorter.quickCheck(SERVICE, "Your OTP is 551177", ARRIVAL, ZONE)
        val none = sorter.quickCheck(SERVICE, "Hello there", ARRIVAL, ZONE)
        val later = sorter.quickCheck(SERVICE, code, ARRIVAL.plusSeconds(60), ZONE)
        for ((case, quick) in listOf(other, none, later).withIndex()) {
            val found = sorter.sort(message(code), quick = quick).codes.codes
            assertEquals(listOf("338812"), found.map { it.value }, "case $case")
            assertEquals(ARRIVAL.plusSeconds(24 * 60 * 60), found.single().expiresAt, "case $case")
        }
    }

    @Test
    fun `a quick check of another message with the same hash code is ignored`() {
        // `P5P: 123456` and `OTP: 123456` have equal string hash codes.
        val other = sorter.quickCheck(SERVICE, "P5P: 123456", ARRIVAL, ZONE)
        val rule = PersonDecisions(spamRules = listOf(SenderSpamRule(SERVICE, ARRIVAL.minusSeconds(60))))

        val result = sorter.sort(message("OTP: 123456"), decisions = rule, quick = other)

        assertEquals(listOf("123456"), result.codes.codes.map { it.value })
        assertEquals(Placement.INBOX, result.placement)
    }

    @Test
    fun `a contact who is not saved may still be near one unless the app says so`() {
        assertEquals(Known.UNKNOWN, SenderFacts(savedContact = Known.NO).nearContact)
        assertEquals(Known.UNKNOWN, SenderFacts().nearContact)
        assertEquals(Known.YES, SenderFacts(savedContact = Known.YES).nearContact)
    }

    @Test
    fun `trying a rule answers for any sample`() {
        val rule = SenderSpamRule(PHONE, ARRIVAL)
        assertEquals(RuleTrial.NOT_MATCHED, sorter.tryRule(rule, null, "x".repeat(100_000)))
    }
}
