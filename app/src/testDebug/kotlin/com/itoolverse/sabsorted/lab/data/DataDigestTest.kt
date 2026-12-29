// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.data

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.sync.SyncWorld
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class DataDigestTest {
    @get:Rule
    val syncWorld = SyncWorld()

    private val world by lazy { CheckWorld(syncWorld) }

    private suspend fun digests() = checkNotNull(digestsOf(syncWorld.databases, syncWorld.store))

    private suspend fun sql(statement: String) {
        syncWorld.user.useWriterConnection { connection -> connection.usePrepared(statement) { it.step() } }
    }

    @Test
    fun `when and under which number leave the digest of decisions alone`() =
        runBlocking {
            world.fill()
            val before = digests()

            sql("UPDATE message_decision SET id = id + 100, change_seq = 99")
            sql("UPDATE message_decision SET bin_at = bin_at + 1 WHERE bin_at IS NOT NULL")
            sql("UPDATE db_info SET last_change = 99")
            val after = digests()

            assertEquals(before.decisions, after.decisions)
            assertNotEquals(before.everything, after.everything)
        }

    @Test
    fun `only the time derived data was lost leaves the whole digest alone`() =
        runBlocking {
            world.fill()
            val before = digests()

            sql("UPDATE db_info SET derived_lost_at = 5")

            assertEquals(before.everything, digests().everything)
        }

    @Test
    fun `a decision that is gone or changed changes the digest`() =
        runBlocking {
            world.fill()
            val changes =
                listOf(
                    "UPDATE message_decision SET starred_at = NULL",
                    "UPDATE message_decision SET corrected_category = NULL",
                    "UPDATE chat_decision SET pinned_at = NULL",
                    "UPDATE sender_rule SET removed_at = 1",
                    "DELETE FROM sender_correction",
                    "DELETE FROM spam_rule",
                )
            changes.forEach {
                val before = digests().decisions
                sql(it)
                assertNotEquals(it, before, digests().decisions)
            }
        }

    @Test
    fun `a database that cannot be read has no digest`() =
        runBlocking {
            syncWorld.databases.userThere = false

            assertNull(digestsOf(syncWorld.databases, syncWorld.store))
        }

    @Test
    fun `a note that moved to another message or came loose changes the digest of decisions`() =
        runBlocking {
            world.fill()
            val before = digests().decisions

            sql("UPDATE message_decision SET provider_id = 8 WHERE bin_at IS NOT NULL")
            val moved = digests().decisions
            sql("UPDATE message_decision SET provider_id = NULL WHERE bin_at IS NOT NULL")

            assertNotEquals(before, moved)
            assertNotEquals(before, digests().decisions)
            assertNotEquals(moved, digests().decisions)
        }
}
