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
        assertEquals(listOf("0 of 3", "0 of 3"), cells("Real messages marked as possible scam"))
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

    private val good = counted(result(spammed.message), result(offered.message))

    private fun Measurement.passedReport() = report(readBaseline(baselineText(this)))

    private fun lastLine(text: String) = text.trimEnd().lines().last()

    @Test
    fun `the last line says passed, failed with how many, or that there is no earlier run`() {
        assertEquals(
            "PASSED: nothing is worse than the last accepted run. The mistakes listed above still exist.",
            lastLine(good.passedReport()),
        )
        assertEquals("NO EARLIER RUN to compare with.", lastLine(good.report()))
        val one = counted(spammed, unknown = listOf(result(spammed.message)))
        assertEquals("FAILED: 1 problem, listed above. NO EARLIER RUN to compare with.", lastLine(one.report()))
        val two = counted(spammed, result(coded.message))
        assertTrue(lastLine(two.passedReport()).matches(Regex("FAILED: \\d+ problems, listed above\\.")))
        assertTrue("These must be zero in both runs: " in good.passedReport())
        assertTrue("known.real-in-spam.all: 1, none is allowed" in report)
    }

    @Test
    fun `under the title it says the messages are made up, and whether the rules were written against them`() {
        fun top(measured: Measurement) =
            measured
                .report()
                .lines()
                .drop(1)
                .take(2)
        val other = result(labelled(set = "other"))
        val against =
            "The rules were written against these messages, so a zero here does not mean zero on real " +
                "messages. The held-back set is the fairer test."
        val notAgainst = "The rules were not written against these messages."

        assertEquals(listOf("All messages are made up.", against), top(good))
        assertEquals(listOf("All messages are made up.", notAgainst), top(counted(other)))
        assertEquals(listOf("All messages are made up.", against), top(counted(other, writtenAgainst = true)))
        assertEquals(
            listOf("All messages are made up.", notAgainst),
            top(counted(result(spammed.message), writtenAgainst = false)),
        )
    }

    @Test
    fun `a wrong value is said to be none shown where none was`() {
        listOf("Wrong amount shown", "Wrong payee shown", "Wrong code lifetime read").forEach {
            assertEquals(List(4) { "none shown" }, cells(it), it)
        }
    }

    @Test
    fun `the words of the report are explained`() {
        val key = report.substringAfter("Words used").substringBefore("The mistakes that matter most")

        listOf("quick check", "unprotected", "OTP", "label").forEach { assertTrue("  $it: " in key, it) }
    }

    @Test
    fun `the second run also shows the brand and protection counts`() {
        val second = report.substringAfter("By language, run B").substringBefore("Other counts are given")

        listOf(
            "Brand on a wrong sender",
            "Brand on a phone number",
            "Code messages left unprotected",
            "Protected with no code expected",
        ).forEach { assertTrue(it in second, it) }
        assertTrue("Other counts are given for run A only." in report)
    }

    @Test
    fun `one of a thing is not said in the plural`() {
        val one = counted(result(labelled()))
        val before = readBaseline(baselineText(counted(result(labelled(1)), result(labelled(2)))))

        assertTrue(
            one
                .report()
                .lines()
                .first()
                .contains(", 1 message, "),
        )
        assertEquals(listOf("the set has 1 message, the baseline 2"), problemsAgainst(before, one))
    }

    @Test
    fun `one practice message in a set is enough to say the rules were written against it`() {
        val mixed = counted(result(labelled(1, set = "other")), result(labelled(2)))

        assertTrue(mixed.report().lines()[2].startsWith("The rules were written against these messages"))
    }

    @Test
    fun `a count the second table leaves out is given where it differs from the first run`() {
        val message = labelled()
        val other = listOf(result(message, amountPaise = 5))

        fun extra(showIds: Boolean) =
            counted(result(message), unknown = other, showIds = showIds)
                .report()
                .substringAfter("Other counts are given for run A only.")
                .substringBefore("What this report")
                .trim()

        assertEquals("Run B differs, Wrong amount shown: 1 of 1: practice-general-001", extra(showIds = true))
        assertEquals("Run B differs, Wrong amount shown: 1 of 1", extra(showIds = false))
        assertFalse("Run B differs" in good.report())
    }

    @Test
    fun `the key says a rule can move or mute an unprotected message`() {
        assertTrue("  unprotected: could be moved to Spam or muted by a rule.\n" in report)
    }

    @Test
    fun `a pass with ids left out says that only counts were compared`() {
        val hidden = counted(result(labelled()), showIds = false)

        assertEquals(
            "PASSED (counts only): nothing is worse than the last accepted run. The mistakes listed above still exist.",
            lastLine(hidden.passedReport()),
        )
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
