// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a row that is written again keeps and takes anew.

package com.itoolverse.sabsorted.data.sync

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.RuleTrial
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

private const val GARDEN = "A made-up line about the garden."
private val FIRST = MessageRef(MessageKind.SMS, 1)

class RewriteTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun senderRule(key: String) {
        val info = checkNotNull(world.user.dao().info())
        val seq = info.lastChange + 1
        world.user.dao().upsertSpamRule(SpamRuleRow(0, SpamRuleType.SENDER, key, world.phone.now, null, seq))
        world.user.dao().putInfo(info.copy(lastChange = seq))
    }

    @Test
    fun `another message at the same id is not held by the one before it`() =
        runBlocking<Unit> {
            senderRule("PHONE_NUMBER:${phoneSender(2)}")
            world.arrive(storedSms(address = phoneSender(1)))
            assertEquals(1L, world.rowOf(FIRST).heldSeq)
            world.store.remove(FIRST)

            world.arrive(storedSms(address = phoneSender(2), body = GARDEN))

            assertEquals(MessagePlace.SPAM, world.rowOf(FIRST).placement)
            assertEquals(0L, world.rowOf(FIRST).heldSeq)
        }

    @Test
    fun `while the SIMs cannot be asked the stored answer for a foreign SIM stays`() =
        runBlocking<Unit> {
            val local = phoneSender(5).removePrefix("+91")
            world.phone.countries = mapOf(2 to "GB")
            world.catchUp.run()
            world.phone.simsKnown = false
            world.decisions.setOnList("PHONE_NUMBER:+91$local", SenderList.BLOCKED, true)

            world.arrive(storedSms(address = local))

            assertEquals(MessagePlace.INBOX, world.rowOf(FIRST).placement)
            assertEquals("true", world.derived.dao().state(SyncKey.ANY_ABROAD))
        }

    @Test
    fun `without a plain stored answer for a foreign SIM the page is not written`() =
        runBlocking<Unit> {
            val driver = BundledSQLiteDriver()
            world.driver.onStep = { _, _ ->
                if (world.lock.isHeld) {
                    runCatching {
                        driver.open(world.derivedFile.path).use { connection ->
                            connection.execSQL("DELETE FROM sync_state WHERE `key` = 'ANY_ABROAD'")
                        }
                    }
                }
            }

            assertEquals(WriteResult.FAILED, world.arrive(storedSms()))
            assertEquals(0, world.rows().size)
        }

    @Test
    fun `a newer word rule catches a message that is sorted already`() =
        runBlocking<Unit> {
            world.arrive(storedSms(body = GARDEN))
            world.decisions.addWordRule(listOf("garden"))

            world.write(FIRST)

            assertEquals(MessagePlace.SPAM, world.rowOf(FIRST).placement)
            assertEquals(1, world.sorted)
        }

    @Test
    fun `a newer word rule catches a message that is sorted again`() =
        runBlocking<Unit> {
            world.arrive(storedSms(body = GARDEN))
            world.decisions.addWordRule(listOf("garden"))
            world.derived.dao().markStale(listOf(checkNotNull(world.rowOf(FIRST).senderKey)))

            world.write(FIRST)

            assertEquals(MessagePlace.SPAM, world.rowOf(FIRST).placement)
        }

    @Test
    fun `a row in Spam takes a matching word rule it did not have`() =
        runBlocking<Unit> {
            world.decisions.addWordRule(listOf("garden"))
            world.arrive(storedSms(body = GARDEN))
            val row = world.rowOf(FIRST)
            // As sorted by a parser that did not yet find the words, and in Spam for another reason.
            world.derived.dao().updateRow(row.unmatched(MessagePlace.SPAM))

            world.write(FIRST)

            assertEquals("1,", world.rowOf(FIRST).wordRuleIds)
        }

    @Test
    fun `a word rule that cannot be tried leaves the row and the page goes on`() =
        runBlocking<Unit> {
            world.arrive(storedSms(id = 1), storedSms(id = 2))
            world.decisions.addWordRule(listOf("garden"))
            world.tries = { _, _, _ -> error("made-up failure") }
            world.store.add(storedSms(id = 3, body = GARDEN))

            val result = world.writer.write(world.stored(FIRST, storedSms(id = 3).ref), Origin.REBUILD)

            assertEquals(WriteResult.WRITTEN, result)
            assertEquals(3, world.rows().size)
        }

    @Test
    fun `a row sorted again by another writer meanwhile is not written back as it was`() =
        runBlocking<Unit> {
            world.arrive(storedSms(body = GARDEN))
            world.decisions.addWordRule(listOf("garden"))
            world.tries = { _, _, _ ->
                runBlocking { world.derived.dao().updateRow(world.rowOf(FIRST).sortedAgain()) }
                RuleTrial.NOT_MATCHED
            }

            world.write(FIRST)

            assertEquals("GOVERNMENT,", world.rowOf(FIRST).tags)
        }

    @Test
    fun `a read flag that is newer than the page is not written over`() =
        runBlocking<Unit> {
            val unread = storedSms()
            world.arrive(unread)
            world.store.setRead(listOf(world.handle(unread)), true, OwnNumbers())
            world.derived.dao().updateState(world.rowOf(FIRST).rowId, unread.box, true)

            world.writer.write(listOf(unread), Origin.IMPORT)

            assertEquals(true, world.rowOf(FIRST).isRead)
            assertNotNull(world.rowOf(FIRST))
        }

    @Test
    fun `the country of a SIM is asked once for a page`() =
        runBlocking<Unit> {
            val page = (1L..20L).map { storedSms(id = it, subId = 1) }
            page.forEach(world.store::add)

            world.writer.write(page, Origin.IMPORT)

            assertEquals(1, world.phone.countryAsks)
        }
}
