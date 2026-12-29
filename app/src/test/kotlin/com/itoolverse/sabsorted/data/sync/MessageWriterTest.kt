// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.derived.HitFilter
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.derived.ValueName
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val CODE_TEXT = "482915 is your OTP to sign in. Do not share it."
private const val PLAIN = "A made-up line about the garden."

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

class MessageWriterTest {
    @get:Rule
    val world = SyncWorld()

    @Test
    fun `a new message gets its row, keys, values and words`() =
        runBlocking<Unit> {
            val message = storedSms(body = CODE_TEXT)

            assertEquals(WriteResult.WRITTEN, world.arrive(message))

            val row = world.rowOf(message.ref)
            assertEquals(Category.OTP, row.category)
            assertEquals(MessagePlace.INBOX, row.placement)
            assertEquals("PHONE_NUMBER:${phoneSender(1)}", row.senderKey)
            assertEquals(RULE_VERSION, row.ruleVersion)
            assertTrue(
                world.derived
                    .dao()
                    .values(listOf(row.rowId))
                    .any { it.name == ValueName.CODE },
            )
            assertEquals(
                listOf(row.rowId),
                world.derived
                    .search()
                    .hits(HitFilter("482915"), 2)
                    .map { it.rowId },
            )
        }

    @Test
    fun `two equal messages stay two rows`() =
        runBlocking<Unit> {
            world.arrive(storedSms(id = 1), storedSms(id = 2))

            assertEquals(2, world.rows().size)
        }

    @Test
    fun `a page is never larger than 500`() {
        val messages = (1L..501L).map { storedSms(id = it) }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { world.writer.write(messages, Origin.IMPORT) }
        }
    }

    @Test
    fun `a row already sorted is not sorted again until it is marked stale`() =
        runBlocking<Unit> {
            val message = storedSms(body = CODE_TEXT)
            world.arrive(message)

            world.write(message.ref)
            assertEquals(1, world.sorted)
            val row = world.rowOf(message.ref)
            assertTrue(
                world.derived
                    .dao()
                    .values(listOf(row.rowId))
                    .isNotEmpty(),
            )

            world.derived.dao().markStale(listOf(checkNotNull(row.senderKey)))
            world.write(message.ref)
            assertEquals(2, world.sorted)
            assertEquals(RULE_VERSION, world.rowOf(message.ref).ruleVersion)
        }

    @Test
    fun `a row marked stale while it was sorted stays stale`() =
        runBlocking<Unit> {
            val message = storedSms()
            world.arrive(message)
            val key = checkNotNull(world.rowOf(message.ref).senderKey)
            world.derived.dao().markStale(listOf(key))
            world.write(message.ref)
            world.beforeSort = { world.derived.dao().markStale(listOf(key)) }
            val row = world.rowOf(message.ref)
            world.derived.dao().updateRow(row.withRuleVersion(RULE_VERSION - 1))

            world.write(message.ref)

            assertEquals(0, world.rowOf(message.ref).ruleVersion)
        }

    @Test
    fun `a code stays protected when a later sorting finds none`() =
        runBlocking<Unit> {
            val message = storedSms(body = CODE_TEXT)
            world.arrive(message)
            val row = world.rowOf(message.ref)
            world.derived.dao().updateRow(row.withRuleVersion(0))
            // A later parser that reads no code in it.
            world.parser = { one, facts ->
                val plain = IncomingMessage(one.sender, PLAIN, one.receivedAt, one.zone)
                MessageSorter().sort(plain, facts)
            }

            world.write(message.ref)

            assertTrue(world.rowOf(message.ref).codeProtected)
        }

    @Test
    fun `another message at the same id takes the row and leaves the note unmatched`() =
        runBlocking<Unit> {
            val old = storedSms(body = CODE_TEXT)
            world.arrive(old)
            world.decisions.setStarred(world.handle(old), true)
            world.store.remove(old.ref)

            val new = storedSms(body = PLAIN)
            world.arrive(new)

            val row = world.rows().single()
            assertEquals(world.exactOf(new), row.exactPrint)
            assertNull(world.noteAt(new.ref)?.starredAt)
            assertNull(world.allNotes().single { it.starredAt != null }.providerId)
            assertTrue(
                world.derived
                    .dao()
                    .values(listOf(row.rowId))
                    .none { it.name == ValueName.CODE },
            )
            assertNotNull(world.derived.dao().state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun `a page that was read before an id got another message writes what is there now`() =
        runBlocking<Unit> {
            val old = storedSms(body = "An old made-up line.")
            val new = storedSms(body = PLAIN)
            world.arrive(new)
            world.decisions.setStarred(world.handle(new), true)

            world.writer.write(listOf(old), Origin.IMPORT)

            assertEquals(world.exactOf(new), world.rows().single().exactPrint)
            assertNotNull(world.noteAt(new.ref)?.starredAt)
        }

    @Test
    fun `a message that is gone is not given a row in place of a newer one`() =
        runBlocking<Unit> {
            val old = storedSms(body = "An old made-up line.")
            world.arrive(storedSms(body = PLAIN))
            world.store.remove(old.ref)

            world.writer.write(listOf(old), Origin.IMPORT)

            assertEquals(world.exactOf(storedSms(body = PLAIN)), world.rows().single().exactPrint)
        }

    @Test
    fun `without access or an answer nothing is written`() =
        runBlocking<Unit> {
            world.phone.ready = false
            assertEquals(WriteResult.NO_ACCESS, world.arrive(storedSms()))
            world.phone.ready = true
            world.arrive(storedSms(id = 2))
            world.store.replace(ref(2), storedSms(id = 2, body = "Another made-up line."))
            world.beforeSort = { world.store.failNext = 1 }

            val result = world.writer.write(listOf(storedSms(id = 2, body = "A third line.")), Origin.NEW)

            assertEquals(WriteResult.FAILED, result)
            assertEquals(world.exactOf(storedSms(id = 2)), world.rows().single().exactPrint)
        }

    @Test
    fun `without the information row of user db nothing is written`() =
        runBlocking<Unit> {
            world.user.useWriterConnection { connection ->
                connection.usePrepared("DELETE FROM db_info") { it.step() }
            }

            assertEquals(WriteResult.FAILED, world.arrive(storedSms()))
            assertTrue(world.rows().isEmpty())
        }

    @Test
    fun `a decision made while the page is being sorted wins`() =
        runBlocking<Unit> {
            val message = storedSms()
            world.beforeSort = { world.decisions.moveToBin(listOf(world.handle(message))) }

            world.arrive(message)

            assertEquals(MessagePlace.BIN, world.rowOf(message.ref).placement)
        }

    @Test
    fun `a word rule added while the page is being sorted catches it`() =
        runBlocking<Unit> {
            var added = false
            world.beforeSort = {
                if (!added) world.decisions.addWordRule(listOf("garden"))
                added = true
            }
            val message = storedSms(body = PLAIN)

            world.arrive(message)

            assertEquals(MessagePlace.SPAM, world.rowOf(message.ref).placement)
        }

    @Test
    fun `a rebuild with a changed key keeps a showing message showing until a newer rule`() =
        runBlocking<Unit> {
            val number = foreignSender(4).removePrefix("+44")
            val english = "PHONE_NUMBER:+44$number"
            addSenderRule(english)
            val message = storedSms(address = number, subId = 1)
            world.arrive(message)
            assertEquals("PHONE_NUMBER:+91$number", world.rowOf(message.ref).senderKey)
            world.phone.countries = mapOf(1 to "GB")

            world.derived.dao().updateRow(world.rowOf(message.ref).withRuleVersion(0))
            world.write(message.ref)
            assertEquals(english, world.rowOf(message.ref).senderKey)
            assertEquals(MessagePlace.INBOX, world.rowOf(message.ref).placement)
            world.catchUp.recomputeAll()
            assertEquals(MessagePlace.INBOX, world.rowOf(message.ref).placement)

            world.decisions.setOnList(english, SenderList.TRUSTED, true)
            world.decisions.setOnList(english, SenderList.TRUSTED, false)
            world.catchUp.run()
            assertEquals(MessagePlace.SPAM, world.rowOf(message.ref).placement)
        }

    private suspend fun addSenderRule(key: String) {
        val info = checkNotNull(world.user.dao().info())
        world.user.dao().upsertSpamRule(
            SpamRuleRow(0, SpamRuleType.SENDER, key, world.phone.now, null, info.lastChange + 1),
        )
        world.user.dao().putInfo(info.copy(lastChange = info.lastChange + 1))
        world.catchUp.run()
    }

    @Test
    fun `an older word rule does not take up a message that it did not catch before`() =
        runBlocking<Unit> {
            world.decisions.addWordRule(listOf("garden"))
            val message = storedSms(body = PLAIN)
            world.arrive(message)
            val row = world.rowOf(message.ref)
            // As sorted by a parser that did not yet find the words.
            world.derived.dao().updateRow(row.unmatched())

            world.write(message.ref)

            assertEquals("", world.rowOf(message.ref).wordRuleIds)
            assertEquals(MessagePlace.INBOX, world.rowOf(message.ref).placement)
        }

    @Test
    fun `the SIM's country is written once for a number without its code`() =
        runBlocking<Unit> {
            val number = phoneSender(5).removePrefix("+91")
            world.phone.countries = mapOf(1 to "IN")
            val local = storedSms(id = 1, address = number, subId = 1)
            val full = storedSms(id = 2, address = phoneSender(6), subId = 1)
            world.arrive(local, full)

            assertEquals("IN", world.noteAt(local.ref)?.country)
            assertNull(world.noteAt(local.ref)?.decidedAt)
            assertNull(world.noteAt(full.ref))

            world.phoneState.setCountries(mapOf(1 to "GB"))
            world.derived.dao().updateRow(world.rowOf(local.ref).withRuleVersion(0))
            world.write(local.ref)
            assertEquals("PHONE_NUMBER:+91$number", world.rowOf(local.ref).senderKey)
        }
}
