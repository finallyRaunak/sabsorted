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
    private val clean = listOf(result(spammed.message), result(offered.message), result(coded.message))

    private val report = counted(spammed, offered, coded, unknown = clean).report()

    private fun cells(
        start: String,
        text: String = report,
    ) = text
        .lines()
        .first { it.trim().startsWith("$start  ") }
        .trim()
        .split(Regex("\\s{2,}"))
        .drop(1)

    @Test
    fun `the first line names the set, its size and the rule version`() {
        assertEquals("Sorting report: practice set, 3 messages, rule version $RULE_VERSION", report.lines().first())
    }

    @Test
    fun `what each run assumes is said under the title, with the words used`() {
        val top = report.substringBefore("The mistakes that matter most")

        listOf("Run A, sender known", "Run B, nothing known", "behaves like run B").forEach {
            assertTrue(it in top, it)
        }
        listOf("real message", "General", "wrong", "missed").forEach { assertTrue("  $it: " in top, it) }
    }

    @Test
    fun `the worst mistakes come first, for both runs, each out of how many`() {
        assertEquals(listOf("1 of 3", "0 of 3"), cells("Real messages put in Spam"))
        assertEquals(listOf("1 of 2", "2 of 2"), cells("Codes missed"))
        assertEquals(listOf("1 of 2", "2 of 2"), cells("Codes missed by the quick check"))
        assertEquals(listOf("1 of 2", "none to check"), cells("Wrong codes offered"))
        assertEquals(listOf("1 of 1", "0 of 1"), cells("Real messages put in Offers"))
        assertEquals(listOf("0 of 2", "0 of 2"), cells("Codes and General messages put in Offers"))
    }

    @Test
    fun `categories and languages are out of how many, and nothing to check is said so`() {
        val byLanguage = report.substringAfter("By language, run A")

        assertEquals(
            listOf("1 of 2", "0 of 1", "none to check", "1 of 3"),
            cells("Real messages put in Spam", byLanguage),
        )
        assertEquals(listOf("1 of 1", "none to check", "none to check", "1 of 1"), cells("People, missed", report))
        assertTrue("By category, run B" in report)
        assertTrue("By language, run B" in report)
    }

    @Test
    fun `what the set labels nowhere is listed from the set, and speed is named`() {
        val notMeasured = report.substringAfter("What this report does not measure")

        assertTrue("Labelled in no message of this set: amounts, payees" in notMeasured)
        assertFalse("one-time codes," in notMeasured)
        assertTrue("Speed" in notMeasured)
    }

    @Test
    fun `the last line says what must be zero and whether the run passed`() {
        val good = counted(result(spammed.message), result(offered.message))
        val passed =
            good
                .report(readBaseline(baselineText(good)))
                .trimEnd()
                .lines()
                .last()

        assertTrue(passed.startsWith("PASSED"), passed)
        assertTrue("must be zero" in passed)
        assertTrue(
            report
                .trimEnd()
                .lines()
                .last()
                .startsWith("FAILED"),
        )
        assertTrue("known.real-in-spam.all: 1, none is allowed" in report)
    }

    @Test
    fun `the report holds no message text, code or sender`() {
        val secrets =
            listOf(spammed, offered, coded).flatMap { listOf(it.message.sms.body, it.message.sms.sender) } +
                listOf("7391", "8264", "5550")

        assertFalse(secrets.any { it in report })
        assertTrue(coded.message.id in report)
    }
}
