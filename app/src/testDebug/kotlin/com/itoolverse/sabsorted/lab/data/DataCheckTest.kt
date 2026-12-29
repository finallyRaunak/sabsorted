// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class DataCheckTest {
    @get:Rule
    val syncWorld = SyncWorld()

    private val world by lazy { CheckWorld(syncWorld) }

    @Before
    fun fill() = runBlocking { world.fill() }

    private fun CheckResult.faulty() = FAULTS.filter { numbers.getValue(it) != 0L }.toSet()

    private fun assertFound(
        vararg faults: String,
        damage: suspend () -> Unit,
    ) = runBlocking {
        damage()
        val result = world.check()
        assertFalse(result.fits)
        assertTrue("found ${result.faulty()}", result.faulty().containsAll(faults.toList()))
    }

    @Test
    fun `data that fits has no fault and every message in one list`() =
        runBlocking {
            val result = world.check()

            assertEquals(emptySet<String>(), result.faulty())
            assertTrue(result.fits)
            assertEquals(10L, result.numbers["messagesInStore"])
            assertEquals(1L, result.numbers["drafts"])
            assertEquals(10L, result.numbers["rows"])
            assertEquals(9, result.listed.size)
            MessagePlace.entries.forEach { assertTrue(it.name, result.numbers.getValue("in" + it.name) > 0) }
            assertEquals(1L, result.numbers["notesBinned"])
            assertEquals(1L, result.numbers["pins"])
            assertEquals(1L, result.numbers["listBLOCKED"])
        }

    @Test
    fun `a message without a row is found`() =
        assertFound("messagesWithoutRow") { world.change(sms(8), "provider_id = 800") }

    @Test
    fun `with many rows missing the lists are still read and hold every message`() =
        runBlocking {
            (100L..160L).forEach { syncWorld.store.add(storedSms(it, body = "Made-up late note $it.", dateMs = it)) }

            val result = world.check()

            assertEquals(setOf("messagesWithoutRow"), result.faulty())
            assertEquals(61L, result.numbers["messagesWithoutRow"])
        }

    @Test
    fun `a row without a message is found`() = assertFound("rowsWithoutMessage") { syncWorld.store.remove(sms(8)) }

    @Test
    fun `a second row of one message is found`() =
        assertFound("rowsDoubled") {
            world.sql("DROP INDEX index_message_kind_provider_id")
            world.change(sms(8), "provider_id = 7")
        }

    @Test
    fun `another date is found`() = assertFound("dateDiffers") { world.change(sms(8), "date_ms = date_ms + 1") }

    @Test
    fun `another box is found`() = assertFound("boxDiffers") { world.change(sms(8), "box = 'SENT'") }

    @Test
    fun `another print is found`() = assertFound("printDiffers") { world.change(sms(8), "exact_print = 'other'") }

    @Test
    fun `a row of an older version is found`() = assertFound("oldVersion") { world.change(sms(8), "rule_version = 0") }

    @Test
    fun `another place is found`() = assertFound("placeDiffers") { world.change(sms(8), "placement = 'SPAM'") }

    @Test
    fun `another category is found`() = assertFound("shownValuesDiffer") { world.change(sms(8), "category = 'OTP'") }

    @Test
    fun `a decision that no row shows is found`() =
        assertFound("decisionsNotApplied", "placeDiffers") { world.change(sms(1), "placement = 'INBOX'") }

    @Test
    fun `a note on another message than its row is found`() =
        assertFound("notesNotOfTheirRow") {
            val other = storedSms(id = 50, body = "Made-up other message.")
            syncWorld.addNote(other, providerId = 8) { it.copy(binAt = 1) }
        }

    @Test
    fun `a change that was never applied is found`() =
        assertFound("changesNotApplied", "decisionsNotApplied") {
            syncWorld.decisions.moveToBin(listOf(world.handle(sms(8))))
        }

    @Test
    fun `another generation is found`() =
        assertFound("generationDiffers") {
            world.sql("UPDATE sync_state SET value = 'other' WHERE `key` = 'GENERATION_ID'")
        }

    @Test
    fun `an unfinished import is found`() =
        assertFound("importUnfinished") { world.sql("DELETE FROM sync_state WHERE `key` = 'IMPORT_FINISHED'") }

    @Test
    fun `a store that cannot be listed is not taken as fitting`() =
        runBlocking {
            val result = world.check(raw = { null })

            assertFalse(result.fits)
            assertTrue(result.numbers.getValue("unread") > 0)
        }

    @Test
    fun `a database that cannot be read is not taken as fitting`() =
        assertFound("unread") { syncWorld.databases.derivedThere = false }

    @Test
    fun `decisions that cannot be read are not taken as fitting`() =
        assertFound("unread") { syncWorld.databases.userThere = false }

    @Test
    fun `a store that stops answering is not taken as fitting`() =
        assertFound("unread") { syncWorld.store.ready = false }

    private fun tampered(change: (ListsRead) -> ListsRead) =
        ListReader { everyChat -> change(world.lists().read(everyChat)) }

    private fun assertListFault(
        fault: String,
        change: (ListsRead) -> ListsRead,
    ) = runBlocking {
        val result = world.check(lists = tampered(change))

        assertEquals(setOf(fault), result.faulty())
    }

    private fun ListsRead.with(
        place: MessagePlace,
        refs: (List<MessageRef>) -> List<MessageRef>,
    ) = ListsRead(places + (place to refs(places.getValue(place))), chatsInTwoLists, failed)

    @Test
    fun `a message in no list is found`() =
        assertListFault("messagesInNoList") { read -> read.with(MessagePlace.BIN) { emptyList() } }

    @Test
    fun `a message in two lists is found`() =
        assertListFault("messagesInTwoLists") { read -> read.with(MessagePlace.SPAM) { it + sms(1) } }

    @Test
    fun `a listed message that is not in the store is found`() =
        assertListFault("listedWithoutMessage") { read -> read.with(MessagePlace.INBOX) { it + sms(99) } }

    @Test
    fun `a message listed elsewhere than it belongs is found`() =
        assertListFault("listPlaceDiffers") { read ->
            read.with(MessagePlace.INBOX) { it - sms(8) }.with(MessagePlace.ARCHIVE) { it + sms(8) }
        }

    @Test
    fun `a list that could not be read is found`() =
        assertListFault("listUnread") { ListsRead(it.places, it.chatsInTwoLists, 1) }

    @Test
    fun `a chat in two lists is found`() = assertListFault("chatsInTwoLists") { ListsRead(it.places, 1, it.failed) }

    @Test
    fun `a read state that differs is found`() =
        assertFound("readDiffers") {
            world.change(sms(8), "is_read = 1 - is_read")
        }

    @Test
    fun `another thread is found`() = assertFound("threadDiffers") { world.change(sms(8), "thread_id = 999") }

    @Test
    fun `each listed message is written with its star and category`() =
        runBlocking {
            val listed = world.check().listed

            assertTrue(listed.any { it.startsWith("INBOX s2 star=1 ") })
            assertTrue(listed.any { it.contains("s6 star=0 cat=OFFERS held=-") })
        }

    @Test
    fun `a message the lists show as not yet sorted is written without its category`() =
        runBlocking {
            val message = storedSms(8, phoneSender(8), "Made-up note 8.", MADE_UP_TIME + 8_000, threadId = 5)
            syncWorld.store.replace(sms(8), message)
            world.change(sms(8), "thread_id = 999")

            val listed = world.check().listed

            assertEquals(listOf("INBOX s8 star=0 cat=- held=-"), listed.filter { " s8 " in it })
        }

    @Test
    fun `the quick comparison is all nothing when the rows have caught up`() =
        runBlocking {
            val numbers = quickCompare(syncWorld.databases, world.raw, RULE_VERSION)

            assertEquals(emptySet<String>(), numbers.filterValues { it != 0L }.keys)
        }

    @Test
    fun `the quick comparison finds each way of being behind`() =
        runBlocking {
            world.change(sms(8), "is_read = 1 - is_read, thread_id = 999, date_ms = 1, box = 'SENT', rule_version = 0")
            world.change(sms(7), "provider_id = 700")
            val numbers = quickCompare(syncWorld.databases, world.raw, RULE_VERSION)

            val behind = "missing extra dateDiffers boxDiffers readDiffers threadDiffers stale".split(' ')
            assertEquals(behind.toSet(), numbers.filterValues { it != 0L }.keys)
        }

    @Test
    fun `the quick comparison counts what it cannot read`() =
        runBlocking {
            val numbers = quickCompare(syncWorld.databases, { null }, RULE_VERSION)

            assertEquals(1L, numbers["unread"])
        }
}
