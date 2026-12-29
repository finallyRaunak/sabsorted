// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.search

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.hitFilter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

private const val MESSAGES = 2_000
private const val SHOWN_FAILURES = 10

class SearchPropertyTest {
    @get:Rule val databases = TestDatabases()

    // All in January 1971, which no text names, so that a month is found by its word alone.
    private fun dateOf(number: Long) =
        LocalDate
            .of(1971, 1, 1)
            .atStartOfDay()
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli() + number

    @Test
    fun everythingAMessageHoldsFindsItInEveryUsualWayOfTypingIt() =
        runBlocking {
            val messages = MadeUpTexts(seed = 7).take(MESSAGES)
            val dao = databases.derived.dao()
            databases.derived.withWriteTransaction {
                messages.forEachIndexed { index, message ->
                    val number = index + 1L
                    val row = dao.insertRow(messageRow(number, listDateMs = dateOf(number)))
                    dao.putSearch(listOf(SearchRow(row, searchText(message.body), "", "")))
                }
            }
            val search = databases.derived.search()
            val found = HashMap<String, Set<Long>>()

            suspend fun find(typed: String) =
                found.getOrPut(typed) {
                    val dates = dateOf(1)..dateOf(1)
                    val wanted = hitFilter(parseQuery(typed), SearchFilter(), null, ZoneOffset.UTC, dates)
                    search.hits(wanted, MESSAGES).mapTo(HashSet()) { it.providerId }
                }

            val missed = mutableListOf<String>()
            messages.forEachIndexed { index, message ->
                message.typed.forEach { typed ->
                    if (index + 1L !in find(typed)) missed += "typed [$typed] in [${message.body}]"
                }
            }

            // Made-up text, so it may be shown.
            assertEquals(missed.take(SHOWN_FAILURES).joinToString("\n"), 0, missed.size)
        }
}
