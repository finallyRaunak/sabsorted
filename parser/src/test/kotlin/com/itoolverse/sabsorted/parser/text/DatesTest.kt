// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class DatesTest {
    private val arrival = LocalDate.of(2026, 12, 20)

    private fun hits(
        body: String,
        on: LocalDate = arrival,
    ) = datesIn(MessageText.of(body), on)

    private fun check(
        expected: LocalDate,
        vararg bodies: String,
    ) {
        for (body in bodies) assertEquals(listOf(expected), hits(body).map { it.date }, body)
    }

    private fun none(vararg bodies: String) {
        for (body in bodies) assertEquals(emptyList<LocalDate>(), hits(body).map { it.date }, body)
    }

    @Test
    fun `number forms are read day first`() {
        val date = LocalDate.of(2026, 12, 27)
        check(date, "27-12-2026", "27/12/26", "27.12.2026", "due 27-12-26.", "on 2026-12-27 ok", "२७-१२-२०२६")
        check(LocalDate.of(2026, 1, 2), "02/01/26")
    }

    @Test
    fun `month names are read in English`() {
        val date = LocalDate.of(2026, 12, 27)
        check(date, "27-Dec", "27 Dec 2026", "27DEC26", "27-Dec-26", "Dec 27", "27 December", "December 27, 2026")
        check(date, "27th Dec", "27-DEC-2026", "27Dec", "27 Dec'26")
        val months =
            "january february march april may june july august september october november december".split(" ")
        for ((index, month) in months.withIndex()) {
            for (name in listOf(month, month.take(3))) {
                assertEquals(index + 1, hits("3 $name").single().date.monthValue, name)
            }
        }
        assertEquals(9, hits("3 Sept").single().date.monthValue)
    }

    @Test
    fun `month names are read in Hindi`() {
        val months =
            listOf(
                "जनवरी",
                "फरवरी",
                "मार्च",
                "अप्रैल",
                "मई",
                "जून",
                "जुलाई",
                "अगस्त",
                "सितंबर",
                "अक्टूबर",
                "नवंबर",
                "दिसंबर",
            )
        for ((index, month) in months.withIndex()) {
            assertEquals(index + 1, hits("2 $month").single().date.monthValue, month)
        }
        for (spelling in listOf("फ़रवरी" to 2, "सितम्बर" to 9, "अक्तूबर" to 10, "नवम्बर" to 11, "दिसम्बर" to 12)) {
            assertEquals(spelling.second, hits("2 ${spelling.first}").single().date.monthValue, spelling.first)
        }
        check(LocalDate.of(2027, 1, 2), "2 जनवरी", "२ जनवरी २०२७")
    }

    @Test
    fun `a date without a year takes the year closest to arrival`() {
        assertEquals(LocalDate.of(2027, 1, 2), hits("2 Jan", LocalDate.of(2026, 12, 30)).single().date)
        assertEquals(LocalDate.of(2026, 12, 30), hits("30 Dec", LocalDate.of(2027, 1, 2)).single().date)
        assertEquals(LocalDate.of(2028, 2, 29), hits("29 Feb", LocalDate.of(2027, 12, 1)).single().date)
        assertEquals(emptyList<Any>(), hits("29 Feb", LocalDate.of(2026, 3, 1)))
    }

    @Test
    fun `relative words give their day, and kal keeps the arrival day`() {
        for (word in listOf("today", "आज", "aaj")) {
            val hit = hits("$word only").single()
            assertEquals(RelativeDay.TODAY to arrival, hit.relative to hit.date, word)
        }
        val tomorrow = hits("Tomorrow").single()
        assertEquals(RelativeDay.TOMORROW to arrival.plusDays(1), tomorrow.relative to tomorrow.date)
        for (word in listOf("कल", "kal")) {
            val hit = hits("$word aayega").single()
            assertEquals(RelativeDay.KAL to arrival, hit.relative to hit.date, word)
        }
        assertEquals(null, hits("27 Dec").single().relative)
    }

    @Test
    fun `a date's range covers all of its words`() {
        val text = MessageText.of("due 27-12-2026 or Dec 28, 2026 today")
        val ranges = datesIn(text, arrival).map { it.words }
        assertEquals(listOf(1..3, 5..7, 8..8), ranges)
    }

    @Test
    fun `impossible dates and other numbers are not dates`() {
        none(
            "31-02-2026",
            "31.04.2026",
            "12/27/2026",
            "31 Nov",
            "0 Jan",
            "32 Dec",
            "1.2.3",
            "27-12",
            "27-12/2026",
            "27 - 12 - 2026",
            "27\nDec",
            "1800-12-12",
            "12-10-11-2026",
            "Rs 27 Dec",
            "27 decimal",
            "Dec 2026",
            "call 24/7",
        )
    }

    @Test
    fun `a number after a month name is a year only when written as one`() {
        for (body in listOf("27 Dec 10:30", "27 Dec 45 items", "Dec 27 1800 555 0199", "27-Dec-10:30")) {
            val hit = hits(body).single()
            assertEquals(LocalDate.of(2026, 12, 27), hit.date, body)
            assertEquals(2, hit.words.count(), body)
        }
    }

    @Test
    fun `a year after a comma is taken`() {
        check(LocalDate.of(2025, 12, 27), "27 Dec, 2025", "Dec 27, 2025")
        check(LocalDate.of(2027, 1, 2), "2 Jan, 2027")
        check(LocalDate.of(2026, 12, 27), "27 Dec, 10 items")
    }

    @Test
    fun `may and mar beside a number are dates`() {
        check(
            LocalDate.of(2027, 5, 5),
            "Bill of Rs 840 due May 5",
            "Delivery expected May 5",
            "due 5 may",
            "aapka bijli bill 5 may tak bharein",
            "May 5",
            "due 5 May, apply online",
            "Thank you. May 5 is the last day",
        )
        check(LocalDate.of(2027, 3, 10), "Credit card payment due Mar 10", "Your parcel is arriving Mar 10", "10 MAR")
    }

    @Test
    fun `may and mar as plain verbs make no date`() {
        for (before in "you we i it they he she this that".split(" ")) none("$before may 5")
        for (after in "be have not also apply take".split(" ")) none("2 may $after used")
        for (after in "ja jao gaya gayi gaye do diya raha rahe".split(" ")) none("10 mar $after")
    }

    @Test
    fun `hostile text is read in little time`() {
        val start = System.nanoTime()
        for (body in listOf("1-".repeat(100_000), "Dec ".repeat(20_000), "1 Dec ".repeat(20_000), "1.".repeat(9_000))) {
            hits(body)
        }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2_000)
    }
}
