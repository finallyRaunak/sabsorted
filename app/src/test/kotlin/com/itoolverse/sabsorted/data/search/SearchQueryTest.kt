// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.search

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

private val INDIA = ZoneId.of("Asia/Kolkata")

class SearchQueryTest {
    private fun months(typed: String) = parseQuery(typed).months.map { it.month to it.year }

    private fun start(day: String) =
        LocalDate
            .parse(day)
            .atStartOfDay(INDIA)
            .toInstant()
            .toEpochMilli()

    @Test
    fun typedTextBecomesPrefixesThatMustAllMatch() {
        assertEquals("rent* 1240*", parseQuery("Rent ₹1,240.00").match)
    }

    @Test
    fun nothingTypedReachesTheIndexAsAnOperatorOrAQuote() {
        val match = parseQuery("\"NEAR/2\" OR AND -NOT body:*()").match

        assertEquals("near* 2* or* and* not* body*", match)
        assertEquals(true, parseQuery("\"*:()- ").isEmpty)
        assertEquals(true, parseQuery("").isEmpty)
    }

    @Test
    fun aTypedPhoneNumberOrMaskIsCutToWhatEveryWritingOfItHolds() {
        assertEquals("9876543210*", parseQuery("+91 98765-43210").anyOf.single().first())
        assertEquals("9876543210*", parseQuery("98765 43210").anyOf.single().first())
        assertEquals("9876543210*", parseQuery("919876543210").anyOf.single().first())
        assertEquals("1234*", parseQuery("XXXX1234").match)
        assertEquals("the start of a long number stays", "12345678901*", parseQuery("12345678901").match)
    }

    @Test
    fun aTypedRunThatMayBeOneNumberOrTwoIsLookedUpBothWays() {
        fun ways(typed: String) = parseQuery(typed).anyOf.singleOrNull()

        assertEquals(listOf("9999123456*", "9999* 123456*"), ways("9999 123456"))
        assertEquals(listOf("18001234567*", "1800* 123* 4567*"), ways("1800 123 4567"))
        assertEquals(listOf("9876543210*", "919876543210*"), ways("919876543210"))
    }

    @Test
    fun aMonthIsAlsoLookedUpInItsOtherSpellings() {
        fun ways(typed: String) =
            parseQuery(typed)
                .months
                .single()
                .matches
                .toSet()

        assertEquals(setOf("march*", "mar"), ways("march"))
        assertEquals(setOf("दिसम्बर*", "दिसंबर", "दिस"), ways("दिसम्बर"))
        assertEquals(setOf("mar* 2026*", "march 2026*"), ways("mar 2026"))
    }

    @Test
    fun aMonthWordInEnglishOrHindiIsAMonthWithOrWithoutItsYear() {
        listOf("march", "Mar", "मार्च").forEach { assertEquals(it, listOf(3 to null), months(it)) }
        listOf("फ़रवरी", "फरवरी", "फ़र॰").forEach { assertEquals(it, listOf(2 to null), months(it)) }
        listOf("sep", "sept", "September", "सितम्बर", "सितंबर", "सित॰").forEach {
            assertEquals(it, listOf(9 to null), months(it))
        }
        assertEquals(listOf(3 to 2026), months("2026 march"))
        assertEquals(listOf(3 to 2026), months("rent march 2026"))
        assertEquals("rent*", parseQuery("rent march 2026").match)
        val withYear = parseQuery("march 2026").months.single()

        assertEquals("march* 2026*", withYear.matches.first())
        assertEquals("a word that starts like a month is not one", emptyList<Any>(), months("marc"))
    }

    @Test
    fun aMonthOfAYearIsThatMonthInThePhonesZone() {
        val month = parseQuery("march 2026").months.single()

        assertEquals(listOf(start("2026-03-01") until start("2026-04-01")), month.ranges(INDIA, 0, 0))
    }

    @Test
    fun aMonthWithoutAYearIsThatMonthOfEveryYearTheMessagesSpan() {
        val month = parseQuery("jan").months.single()

        assertEquals(
            listOf(2024, 2025, 2026).map { start("$it-01-01") until start("$it-02-01") },
            month.ranges(INDIA, start("2024-06-01"), start("2026-06-01")),
        )
    }
}
