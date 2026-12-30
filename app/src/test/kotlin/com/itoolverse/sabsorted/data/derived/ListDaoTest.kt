// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.derived

import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.fake.RecordingDriver
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ListDaoTest {
    private val recorder = RecordingDriver()

    @get:Rule val databases = TestDatabases { GuardedDriver(recorder) }

    private suspend fun add(id: Long) {
        databases.derived.dao().insertRow(messageRow(providerId = id))
    }

    private suspend fun listed(
        id: Long,
        listDateMs: Long,
        late: Boolean = true,
    ) {
        val dateMs = if (late) listDateMs - 1 else listDateMs
        databases.derived.dao().insertRow(messageRow(providerId = id, listDateMs = listDateMs, dateMs = dateMs))
    }

    @Test
    fun rowsListedLaterThanTheStoreDatesThemArePagedByListDateAndRow() =
        runBlocking {
            listed(1, 100)
            listed(2, 200)
            listed(3, 200)
            listed(4, 300, late = false)
            listed(5, 50)
            val lists = databases.derived.lists()

            val first = lists.listedLate(100, Long.MAX_VALUE, Long.MAX_VALUE, 2)
            val second = lists.listedLate(100, first.last().listDateMs, first.last().rowId, 2)

            assertEquals(listOf(3L, 2L), first.map { it.providerId })
            assertEquals(listOf(1L), second.map { it.providerId })
        }

    @Test
    fun theLateRowsAreReadFromTheIndexOfListDatesWithoutASort() =
        runBlocking {
            databases.derived.lists().listedLate(0, Long.MAX_VALUE, Long.MAX_VALUE, 1)

            val plan =
                recorder
                    .plansOf(databases.derivedFile.path, "message")
                    .single { steps -> steps.any { "list_date_ms" in it } }

            assertTrue(plan.toString(), plan.any { "USING INDEX index_message_list_date_ms (list_date_ms>" in it })
            assertTrue(plan.toString(), plan.none { "TEMP B-TREE" in it })
        }

    @Test
    fun aChatsRowKeysComeFromTheIndexOfChatKeysAndAllRowKeysInTheOrderOfTheTable() =
        runBlocking {
            add(1)
            add(2)
            val lists = databases.derived.lists()

            assertEquals(listOf(1L, 2L), lists.chatRowKeys("chat-a", 0, 5).map { it.providerId })
            assertEquals(listOf(2L), lists.rowKeys(1, 5).map { it.providerId })

            val plans =
                recorder
                    .plansOf(databases.derivedFile.path, "message")
                    .map { it.toString() }
                    .filter { "SEARCH" in it }
            println(plans)
            assertTrue(plans.toString(), plans.any { "index_message_chat_key (chat_key=? AND rowid>?)" in it })
            assertTrue(plans.toString(), plans.any { "USING INTEGER PRIMARY KEY (rowid>?)" in it })
            assertTrue(plans.toString(), plans.none { "TEMP B-TREE" in it })
        }
}
