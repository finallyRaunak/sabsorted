// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BaselineTest {
    private fun money(number: Int) = labelled(number, ExpectedCategory.MONEY, language = Language.OTHER, set = "secret")

    private fun missed(vararg numbers: Int) =
        counted(*(1..3).map { result(money(it), category(it in numbers)) }.toTypedArray())

    private fun category(missed: Boolean) =
        if (missed) com.itoolverse.sabsorted.parser.Category.GENERAL else com.itoolverse.sabsorted.parser.Category.MONEY

    private fun baselineOf(measured: Measurement) = readBaseline(baselineText(measured))

    @Test
    fun `a run is no problem against its own baseline`() {
        val now = missed(1)

        assertEquals(emptyList<String>(), problemsAgainst(baselineOf(now), now))
        assertEquals(emptyList<String>(), betterThan(baselineOf(now), now))
    }

    @Test
    fun `a baseline is read back as it is written`() {
        val now = missed(1, 2)
        val read = baselineOf(now)

        assertEquals(3, read.messages)
        assertEquals(now.counts(), read.counts)
        assertEquals(listOf("secret-money-001", "secret-money-002"), read.ids["known.fell-to-general.all"])
    }

    @Test
    fun `a new id is a problem although the count is the same`() {
        val problems = problemsAgainst(baselineOf(missed(1)), missed(2))

        assertTrue("known.fell-to-general.all: new against the baseline: secret-money-002" in problems)
    }

    @Test
    fun `an id that is gone is better than the baseline and no failure`() {
        val before = baselineOf(missed(1, 2))

        assertEquals(emptyList<String>(), problemsAgainst(before, missed(1)))
        assertTrue(
            "known.fell-to-general.all: better than the baseline, update it: secret-money-002" in
                betterThan(before, missed(1)),
        )
    }

    @Test
    fun `a higher count is a problem`() {
        val problems = problemsAgainst(baselineOf(missed()), missed(3))

        assertTrue("known.fell-to-general.all: 1, the baseline has 0: secret-money-003" in problems)
    }

    @Test
    fun `a set with no messages is a problem`() {
        val empty = counted()

        assertEquals(listOf("the set has no messages"), problemsAgainst(baselineOf(empty), empty))
    }

    @Test
    fun `another number of messages is a problem`() {
        val before = baselineOf(missed())
        val fewer = counted(result(money(1), category(false)))

        assertEquals(listOf("the set has 1 messages, the baseline 3"), problemsAgainst(before, fewer))
    }

    @Test
    fun `false spam and a brand on any wrong sender are problems whatever the baseline says`() {
        val phone = labelled(1, sender = phoneSender(n = 1), set = "other")
        val header = labelled(2, set = "other")
        val now =
            counted(
                result(phone, placement = Placement.SPAM),
                result(header, brandId = "DMKITE"),
                unknown = listOf(result(phone, brandId = "DMQUIL"), result(header)),
            )

        assertEquals(
            listOf(
                "known.real-in-spam.all: 1, none is allowed: other-general-001",
                "known.brand-wrong-sender.all: 1, none is allowed: other-general-002",
                "unknown.brand-wrong-sender.all: 1, none is allowed: other-general-001",
                "unknown.brand-on-phone.all: 1, none is allowed: other-general-001",
            ),
            problemsAgainst(baselineOf(now), now),
        )
    }

    @Test
    fun `a missed or wrong code is a problem in the practice set only, in either run and check`() {
        fun coded(set: String): Measurement {
            val message = labelled(1, expected = Expected(codes = listOf("7391")), set = set)
            val right = result(message, codes = listOf("7391"), quickCodes = listOf("5550"))
            return counted(right, unknown = listOf(result(message)))
        }
        val practice = coded("practice")
        val other = coded("other")

        assertEquals(
            listOf(
                "known.quick-code-missed",
                "known.quick-wrong-code",
                "unknown.code-missed",
                "unknown.quick-code-missed",
            ),
            problemsAgainst(baselineOf(practice), practice).map { it.substringBefore(".all") },
        )
        assertEquals(emptyList<String>(), problemsAgainst(baselineOf(other), other))
    }

    @Test
    fun `with ids left out, the baseline and the problems hold counts only`() {
        fun hidden(vararg missed: Int) =
            counted(*(1..3).map { result(money(it), category(it in missed)) }.toTypedArray(), showIds = false)
        val before = baselineText(hidden(1))

        assertFalse("secret-" in before)
        assertEquals(emptyList<String>(), problemsAgainst(readBaseline(before), hidden(2)))
        val worse = problemsAgainst(readBaseline(before), hidden(1, 2))
        assertTrue("known.fell-to-general.all: 2, the baseline has 1" in worse)
        assertFalse(worse.any { "secret-" in it })
        assertFalse("secret-" in hidden(1, 2).report(readBaseline(before)))
    }
}
