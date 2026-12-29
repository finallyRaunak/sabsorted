// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.derived

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.fake.RecordingDriver
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DerivedDaoTest {
    private val recorder = RecordingDriver()

    @get:Rule val databases = TestDatabases { GuardedDriver(recorder) }

    private val dao get() = databases.derived.dao()

    private suspend fun insert(vararg rows: MessageRow): List<Long> = rows.map { dao.insertRow(it) }

    private fun List<MessageRow>.ids() = map { it.providerId }

    private suspend fun searchable(): List<Long> =
        databases.derived.withWriteTransaction {
            usePrepared("SELECT rowid FROM search_index ORDER BY rowid") { statement ->
                buildList { while (statement.step()) add(statement.getLong(0)) }
            }
        }

    @Test
    fun rowsAreFoundByKindAndAndroidsNumber() =
        runBlocking {
            insert(messageRow(1), messageRow(2), messageRow(2, kind = MessageKind.MMS), messageRow(3))

            assertEquals(listOf(1L, 3L), dao.rowsAt(MessageKind.SMS, listOf(3, 1, 9)).ids())
            assertEquals(listOf(MessageKind.MMS), dao.rowsAt(MessageKind.MMS, listOf(2)).map { it.kind })
        }

    @Test
    fun onlyOneRowCanStandForAMessage() {
        runBlocking { insert(messageRow(1)) }

        assertThrows(Exception::class.java) { runBlocking { insert(messageRow(1)) } }
    }

    @Test
    fun aRangeOfNumbersComesAPageAtATime() =
        runBlocking {
            insert(*(1L..6L).map { messageRow(it) }.toTypedArray(), messageRow(3, kind = MessageKind.MMS))

            assertEquals(listOf(2L, 3L), dao.rowsBetween(MessageKind.SMS, 2, 5, 2).ids())
            assertEquals(listOf(4L, 5L), dao.rowsBetween(MessageKind.SMS, 4, 5, 2).ids())
            assertEquals(listOf(5L, 6L), dao.rowsAfterId(MessageKind.SMS, 4, 5).ids())
            assertEquals(listOf(1L, 2L), dao.rowsAfterId(MessageKind.SMS, 0, 2).ids())
        }

    @Test
    fun rowsOfASenderAChatAndAllRowsArePagedByTheirRowNumber() =
        runBlocking {
            val rows =
                insert(
                    messageRow(5),
                    messageRow(4, senderKey = "sender-b", chatKey = "chat-b"),
                    messageRow(3, wordRuleIds = "7,"),
                    messageRow(2),
                )

            assertEquals(listOf(5L, 3L), dao.rowsWithSender("sender-a", 0, 2).ids())
            assertEquals(listOf(2L), dao.rowsWithSender("sender-a", rows[2], 2).ids())
            assertEquals(listOf(5L, 3L), dao.rowsInChat("chat-a", 0, 2).ids())
            assertEquals(listOf(4L), dao.rowsInChat("chat-b", 0, 2).ids())
            assertEquals(listOf(3L), dao.rowsWithWordRules(0, 2).ids())
            assertEquals(listOf(3L, 2L), dao.allRows(rows[1], 5).ids())
            assertEquals(4, dao.count())
        }

    @Test
    fun rowsThatMayBeTheSameMessageAreFoundByTheirPrint() =
        runBlocking {
            insert(messageRow(2, fingerprint = "same"), messageRow(1, fingerprint = "same"), messageRow(3))

            assertEquals(listOf(1L, 2L), dao.rowsWithFingerprint(MessageKind.SMS, listOf("same")).ids())
            assertEquals(emptyList<Long>(), dao.rowsWithFingerprint(MessageKind.MMS, listOf("same")).ids())
        }

    @Test
    fun placingARowChangesOnlyWhereAndHowItIsListed() =
        runBlocking {
            val row = insert(messageRow(1)).single()

            val reason = Reason.USER_MOVED_MESSAGE
            val changed = dao.updatePlacement(row, Category.MONEY, reason, MessagePlace.SPAM, "made-up")

            val placed = dao.allRows(0, 1).single()
            assertEquals(1, changed)
            assertEquals(Category.MONEY, placed.category)
            assertEquals(Reason.USER_MOVED_MESSAGE, placed.reason)
            assertEquals(MessagePlace.SPAM, placed.placement)
            assertEquals("made-up", placed.warnings)
            assertEquals(Category.GENERAL, placed.ruleCategory)
        }

    @Test
    fun readStateAndBoxChangeWithoutTheRestOfTheRow() =
        runBlocking {
            val row = insert(messageRow(1)).single()

            assertEquals(1, dao.updateState(row, MessageBox.FAILED, true))

            val now = dao.allRows(0, 1).single()
            assertEquals(MessageBox.FAILED to true, now.box to now.isRead)
        }

    @Test
    fun aRowIsWrittenAgainUnderItsOwnNumber() =
        runBlocking {
            val row = insert(messageRow(1)).single()

            assertEquals(1, dao.updateRow(messageRow(1, rowId = row, chatKey = "chat-b")))

            assertEquals(row to "chat-b", dao.allRows(0, 5).single().let { it.rowId to it.chatKey })
        }

    @Test
    fun aNewGenerationForgetsWhatWasAppliedAndWhichWordRulesCaught() =
        runBlocking {
            insert(messageRow(1, wordRuleIds = "1,", rulesSeq = 4), messageRow(2, rulesSeq = 2))
            dao.putState(SyncKey.APPLIED_CHANGE, "9")

            dao.resetGeneration()

            assertEquals(listOf("" to 0L, "" to 0L), dao.allRows(0, 5).map { it.wordRuleIds to it.rulesSeq })
            assertEquals("0", dao.state(SyncKey.APPLIED_CHANGE))
        }

    @Test
    fun removingARowTakesItsValuesAndItsWordsWithIt() =
        runBlocking {
            val (gone, stays) = insert(messageRow(1), messageRow(2))
            listOf(gone, stays).forEach {
                dao.putValues(listOf(ExtractedValueRow(it, ValueName.AMOUNT, 0, numberValue = 100)))
                dao.putSearch(listOf(SearchRow(it, "made up words", "sender", "")))
            }

            dao.deleteRows(listOf(gone))

            assertEquals(listOf(2L), dao.allRows(0, 5).ids())
            assertEquals(listOf(stays), dao.values(listOf(gone, stays)).map { it.rowId })
            assertEquals(listOf(stays), searchable())
        }

    @Test
    fun valuesAndWordsCanBeReplaced() =
        runBlocking {
            val row = insert(messageRow(1)).single()
            dao.putValues(listOf(ExtractedValueRow(row, ValueName.CODE, 0, textValue = "111111")))
            dao.putSearch(listOf(SearchRow(row, "first words", "sender", "")))

            dao.putValues(listOf(ExtractedValueRow(row, ValueName.CODE, 0, textValue = "222222")))
            dao.putSearch(listOf(SearchRow(row, "second words", "sender", "")))

            assertEquals(listOf("222222"), dao.values(listOf(row)).map { it.textValue })
            assertEquals(listOf(row), searchable())
            dao.deleteValues(listOf(row))
            dao.deleteSearch(listOf(row))
            assertEquals(0, dao.values(listOf(row)).size + searchable().size)
        }

    @Test
    fun rowsSortedByOlderRulesComeNewestFirst() =
        runBlocking {
            insert(
                messageRow(1, ruleVersion = 1, rulesSeq = 5),
                messageRow(2, ruleVersion = 2, rulesSeq = 5),
                messageRow(3, ruleVersion = 2, rulesSeq = 4),
                messageRow(4, ruleVersion = 0, rulesSeq = 5),
            )

            assertEquals(listOf(4L, 3L, 1L), dao.staleRows(2, 5, 10).ids())
            assertEquals(listOf(4L, 3L), dao.staleRows(2, 5, 2).ids())
        }

    @Test
    fun staleRowsCanGoOnBelowOnesThatStayedStale() =
        runBlocking {
            insert(messageRow(1, listDateMs = 10), messageRow(2, listDateMs = 20), messageRow(3, listDateMs = 20))

            val first = dao.staleRows(2, 0, 1).single()
            val second = dao.staleRows(2, 0, 1, first.listDateMs, first.rowId).single()
            val third = dao.staleRows(2, 0, 1, second.listDateMs, second.rowId).single()

            assertEquals(listOf(3L, 2L, 1L), listOf(first, second, third).ids())
        }

    @Test
    fun rowsOfASenderCanBeMarkedToBeSortedAgain() =
        runBlocking {
            insert(messageRow(1), messageRow(2, senderKey = "sender-b"), messageRow(3, senderKey = null))

            assertEquals(1, dao.markStale(listOf("sender-b")))

            assertEquals(listOf(2L), dao.staleRows(1, 0, 10).ids())
        }

    @Test
    fun stateAndKnownContactsAreReplaced() =
        runBlocking {
            assertNull(dao.state(SyncKey.GENERATION_ID))
            dao.putState(SyncKey.GENERATION_ID, "a")
            dao.putState(SyncKey.GENERATION_ID, "b")
            dao.replaceContacts(listOf(KnownContactRow("sender-a", "Made Up One")))
            dao.replaceContacts(listOf(KnownContactRow("sender-b", "Made Up Two")))

            assertEquals("b", dao.state(SyncKey.GENERATION_ID))
            assertEquals(listOf("sender-b"), dao.knownContacts().map { it.senderKey })
        }

    @Test
    fun aPageThatFailsHalfWayLeavesNoRowNoValueAndNoWords() {
        runBlocking {
            runCatching {
                databases.derived.withWriteTransaction<Unit> {
                    val row = dao.insertRow(messageRow(1))
                    dao.putValues(listOf(ExtractedValueRow(row, ValueName.AMOUNT, 0, numberValue = 1)))
                    dao.putSearch(listOf(SearchRow(row, "made up", "sender", "")))
                    dao.putState(SyncKey.HIGHEST_SMS_ID, "1")
                    error("made-up failure")
                }
            }

            assertEquals(0, dao.count())
            assertEquals(emptyList<Long>(), searchable())
            assertNull(dao.state(SyncKey.HIGHEST_SMS_ID))
        }
    }

    /** Each query with what its plan has to name, so that one which walks the whole table does not pass. */
    @Test
    fun theStaleChatAndPlacingQueriesUseAnIndex() {
        val byPlace = "index_message_kind_provider_id"
        val byRow = "INTEGER PRIMARY KEY"
        val queries: List<Pair<List<String>, suspend () -> Any>> =
            listOf(
                listOf("index_message_rule_version_list_date_ms", "index_message_rules_seq") to
                    { dao.staleRows(2, 1, 10) },
                listOf("index_message_chat_key") to { dao.rowsInChat("chat-a", 0, 10) },
                listOf("index_message_sender_key") to { dao.rowsWithSender("sender-a", 0, 10) },
                listOf(byPlace) to { dao.rowsAt(MessageKind.SMS, listOf(1, 2)) },
                listOf(byPlace) to { dao.rowsBetween(MessageKind.SMS, 1, 9, 10) },
                listOf(byPlace) to { dao.rowsAfterId(MessageKind.SMS, 1, 10) },
                listOf("index_message_fingerprint") to { dao.rowsWithFingerprint(MessageKind.SMS, listOf("print-1")) },
                listOf(byRow) to { dao.rowsWithWordRules(0, 10) },
                listOf(byRow) to { dao.allRows(0, 10) },
            )
        runBlocking { insert(messageRow(1)) }

        queries.forEach { (named, query) ->
            recorder.statements.clear()
            runBlocking { query() }
            val plan = recorder.plansOf(databases.derivedFile.path, "message").single().joinToString()

            named.forEach { assertTrue("$it not in $plan", it in plan) }
            assertTrue(plan, Regex("SCAN message(?! USING)").find(plan) == null)
        }
    }
}
