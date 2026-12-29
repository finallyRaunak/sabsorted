// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalTime

class TimesTest {
    private fun times(body: String) = timesIn(MessageText.of(body)).map { it.time }

    private fun check(
        hour: Int,
        minute: Int,
        vararg bodies: String,
    ) {
        for (body in bodies) assertEquals(listOf(LocalTime.of(hour, minute)), times(body), body)
    }

    private fun none(vararg bodies: String) {
        for (body in bodies) assertEquals(emptyList<LocalTime>(), times(body), body)
    }

    @Test
    fun `am and pm times are read`() {
        check(19, 0, "by 7 pm today", "7pm", "7 PM.")
        check(19, 30, "7:30 pm", "7:30pm", "7.30 pm")
        check(7, 0, "7 am")
        check(0, 15, "12:15 am")
        check(12, 0, "12 pm")
    }

    @Test
    fun `a time with a colon is read on the 24 hour clock`() {
        check(19, 30, "valid till 19:30", "19:30:45 IST", "at 19:30 hrs")
        check(0, 5, "00:05")
    }

    @Test
    fun `a part of the day with baje gives the hour`() {
        check(19, 0, "शाम 7 बजे", "shaam 7 baje", "शाम को ७ बजे")
        check(19, 30, "शाम 7:30 बजे")
        check(21, 0, "raat 9 baje", "रात 9 बजे")
        check(0, 0, "raat 12 baje")
        check(2, 0, "रात 2 बजे")
        check(10, 0, "subah 10 baje", "सुबह 10 बजे")
        check(12, 0, "दोपहर 12 बजे")
        check(16, 0, "dopahar 4 baje")
        check(19, 0, "19 baje")
    }

    @Test
    fun `a time's range covers all of its words`() {
        val text = MessageText.of("aaj शाम 7 बजे, or 7:30 pm")
        assertEquals(listOf(1..3, 5..7), timesIn(text).map { it.words })
    }

    @Test
    fun `other numbers are not times`() {
        none(
            "25:00",
            "19:60",
            "7:5",
            "13 pm",
            "0 am",
            "9 baje",
            "9:30 baje",
            "dopahar 9 baje",
            "subah 12 baje",
            "Rs 7 pm",
            "7\npm",
            "ratio 1:2",
            "1:23:4567",
        )
    }

    @Test
    fun `am and pm may be written with points`() {
        check(19, 0, "at 7 p.m. today", "7p.m.", "7 P.M.")
        check(7, 0, "7 a.m.")
        check(19, 30, "7:30 p.m.", "7.30 p.m.")
        val text = MessageText.of("by 7 p.m. today")
        assertEquals(listOf(1..3), timesIn(text).map { it.words })
        none("7 p m", "7 p. m.", "plot 7 a")
    }
}
