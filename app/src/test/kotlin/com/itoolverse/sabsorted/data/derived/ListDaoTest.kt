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
