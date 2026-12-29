// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Placement
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReportTest {
    private val spammed = result(labelled(1), placement = Placement.SPAM)
    private val offered = result(labelled(2, ExpectedCategory.PEOPLE), Category.OFFERS)
    private val coded =
        result(
            labelled(3, expected = Expected(codes = listOf("7391", "8264")), language = Language.HINDI),
            codes = listOf("7391", "5550"),
        )

    private val report = counted(spammed, offered, coded).report()

    private fun line(start: String) = report.lines().first { it.trim().startsWith(start) }.trim()

    private fun endOf(start: String) = line(start).removePrefix(start).trim()

    @Test
    fun `the first line names the set, its size and the rule version`() {
        assertEquals("Sorting report: practice set, 3 messages, rule version $RULE_VERSION", report.lines().first())
    }

    @Test
    fun `the four worst mistakes come first, each out of how many`() {
        assertEquals("1 of 3", endOf("Real messages put in Spam"))
        assertEquals("1 of 2", endOf("Codes missed"))
        assertEquals("1 of 2", endOf("Wrong codes offered"))
        assertEquals("1 of 3", endOf("Real messages put in Offers"))
        assertTrue(report.indexOf("Real messages put in Offers") < report.indexOf("By category"))
        assertTrue(report.indexOf("By category") < report.indexOf("By language"))
    }

    @Test
    fun `the report holds no message text, code or sender`() {
        val secrets =
            listOf(spammed, offered, coded).flatMap { listOf(it.first.sms.body, it.first.sms.sender) } +
                listOf("7391", "8264", "5550")

        assertFalse(secrets.any { it in report })
        assertTrue(coded.first.id in report)
    }

    @Test
    fun `counts that are no higher than the baseline are no problem`() {
        val now = counted(result(labelled(1, ExpectedCategory.MONEY)))

        assertEquals(emptyList<String>(), problemsAgainst(now.counts(), now))
    }

    @Test
    fun `a count above the baseline is a problem, and one not in it is read as none`() {
        val now = counted(result(labelled(1, ExpectedCategory.MONEY, language = Language.OTHER)))

        assertEquals(
            listOf(
                "category-general-wrong.all: 1, the baseline has 0: practice-money-001",
                "category-money-missed.all: 1, the baseline has 0: practice-money-001",
                "fell-to-general.all: 1, the baseline has 0: practice-money-001",
            ),
            problemsAgainst(emptyMap(), now).sorted(),
        )
    }

    @Test
    fun `false spam and a brand on a phone number are problems whatever the baseline says`() {
        val phone = labelled(1, sender = phoneSender(n = 1), set = "other-set")
        val now = counted(result(phone, placement = Placement.SPAM, brandId = "DMQUIL"))

        assertEquals(
            listOf(
                "real-in-spam.all: 1, none is allowed: other-set-general-001",
                "brand-on-phone.all: 1, none is allowed: other-set-general-001",
            ),
            problemsAgainst(now.counts(), now),
        )
    }

    @Test
    fun `a missed or wrong code is a problem in the practice set only`() {
        fun coded(set: String) =
            counted(
                result(labelled(1, expected = Expected(codes = listOf("7391")), set = set), codes = listOf("5550")),
            )
        val practice = coded("practice")
        val other = coded("other")

        assertEquals(2, problemsAgainst(practice.counts(), practice).size)
        assertEquals(emptyList<String>(), problemsAgainst(other.counts(), other))
    }

    @Test
    fun `a baseline is read back as it is written`() {
        val counts = counted(spammed, offered, coded).counts()

        assertEquals(counts, readBaseline(baselineText(counts)))
    }
}
