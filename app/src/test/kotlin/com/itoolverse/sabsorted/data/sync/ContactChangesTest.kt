// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.KnownContactRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

class ContactChangesTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun started() {
        world.store.add(storedSms(id = 1, address = phoneSender(1)))
        world.store.add(storedSms(id = 2, address = phoneSender(2)))
        world.import.run()
    }

    private suspend fun versions() = listOf(1L, 2L).map { world.rowOf(ref(it)).ruleVersion }

    private val saved = listOf(Contact(phoneSender(1), "Made-up Person"))

    @Test
    fun `a new, renamed or removed contact makes its messages stale`() =
        runBlocking<Unit> {
            started()
            val others = listOf(saved, listOf(Contact(phoneSender(1), "Another Made-up")), emptyList())
            others.forEachIndexed { index, contacts ->
                world.phone.contacts = contacts
                val marks = world.derived.dao().staleMarks()

                world.contacts.run()

                assertEquals("change $index", listOf(0, RULE_VERSION), versions())
                assertEquals("change $index", marks + 1, world.derived.dao().staleMarks())
                world.writer.write(world.stored(ref(1)), Origin.REBUILD)
            }
        }

    @Test
    fun `a contact without messages still counts the change`() =
        runBlocking<Unit> {
            started()
            world.phone.contacts = listOf(Contact(phoneSender(9), "Made-up Person"))

            world.contacts.run()

            assertEquals(1L, world.derived.dao().staleMarks())
        }

    @Test
    fun `unchanged or unreadable contacts change nothing`() =
        runBlocking<Unit> {
            started()
            world.phone.contacts = saved
            world.contacts.run()
            val marks = world.derived.dao().staleMarks()

            world.contacts.run()
            world.phone.contacts = null
            world.contacts.run()

            assertEquals(marks, world.derived.dao().staleMarks())
            assertEquals(
                1,
                world.derived
                    .dao()
                    .knownContacts()
                    .size,
            )
        }

    private suspend fun named() =
        StoredSearchRepository(world.databases, world.store, world.phone) { OwnNumbers() }
            .search("Made-up Person", SearchFilter(), null, 10)
            .messages
            .map { it.handle.ref.id }

    // One message read in with its contact's name, one that arrives while contacts cannot be read.
    private suspend fun arrivedWithoutContacts() {
        world.phone.contacts = saved
        world.contacts.run()
        world.store.add(storedSms(id = 1, address = phoneSender(1)))
        world.import.run()
        world.phone.contacts = null
        world.restart()
        world.store.add(storedSms(id = 2, address = phoneSender(1), dateMs = MADE_UP_TIME + 1_000))
        world.startup.run()
    }

    @Test
    fun `a name missed while contacts could not be read is found once they can, though nothing changed`() =
        runBlocking<Unit> {
            arrivedWithoutContacts()
            assertEquals(listOf(1L), named())

            world.phone.contacts = saved
            world.restart()
            world.startup.run()

            assertEquals(listOf(2L, 1L), named())
            // Done once: a later start finds nothing to sort again.
            val marks = world.derived.dao().staleMarks()
            val sorted = world.sorted
            world.restart()
            world.startup.run()
            assertEquals(marks to sorted, world.derived.dao().staleMarks() to world.sorted)
        }

    @Test
    fun `while contacts stay unreadable nothing is sorted again`() =
        runBlocking<Unit> {
            arrivedWithoutContacts()
            val marks = world.derived.dao().staleMarks()
            val sorted = world.sorted

            repeat(2) {
                world.restart()
                world.startup.run()
            }

            assertEquals(marks to sorted, world.derived.dao().staleMarks() to world.sorted)
        }

    @Test
    fun `a death after the rows are marked still ends with the name`() =
        runBlocking<Unit> {
            arrivedWithoutContacts()
            world.phone.contacts = saved
            // Marked and not yet sorted again.
            world.contacts.run()
            world.restart()

            world.startup.run()

            assertEquals(listOf(2L, 1L), named())
        }

    private val marked = listOf(Contact(phoneSender(1), "Qzxwvjk Marker"))

    private suspend fun found(typed: String) =
        StoredSearchRepository(world.databases, world.store, world.phone) { OwnNumbers() }
            .search(typed, SearchFilter(), null, 10)
            .messages
            .map { it.handle.ref.id }

    private suspend fun readInWithAName() {
        world.phone.contacts = marked
        world.contacts.run()
        world.store.add(storedSms(id = 1, address = phoneSender(1)))
        // Beside another, as an index of one row is emptied whole when that row changes.
        world.store.add(storedSms(id = 2, address = phoneSender(2), body = "Plain words."))
        world.import.run()
        assertEquals(listOf(1L), found("qzxwvjk"))
    }

    // The index may leave out the first letters of a word, and keeps it in lower case.
    private fun holdsTheName() =
        listOf(world.derivedFile, File(world.derivedFile.path + "-wal"))
            .any { it.exists() && "wvjk" in it.readText(Charsets.ISO_8859_1).lowercase() }

    private suspend fun start() {
        world.restart()
        world.startup.run()
    }

    private suspend fun sorting() = world.rows().map { listOf(it.placement, it.category, it.warnings, it.ruleVersion) }

    @Test
    fun `withdrawn access forgets the names and leaves the messages as they are`() =
        runBlocking<Unit> {
            readInWithAName()
            assertTrue("on disk before", holdsTheName())
            val before = sorting()
            val sorted = world.sorted
            world.phone.contactsAllowed = false

            start()

            assertEquals(emptyList<Long>(), found("qzxwvjk"))
            assertEquals(emptyList<KnownContactRow>(), world.derived.dao().knownContacts())
            assertEquals("in a byte of the file", false, holdsTheName())
            assertEquals(listOf(1L), found("made"))
            assertEquals(listOf(1L), found(phoneSender(1)))
            // Nothing is sorted again for it, so nothing can move.
            assertEquals(before to sorted, sorting() to world.sorted)
            val marks = world.derived.dao().staleMarks()
            start()
            assertEquals(marks, world.derived.dao().staleMarks())
        }

    @Test
    fun `contacts that fail to be read while access is there are not forgotten`() =
        runBlocking<Unit> {
            readInWithAName()
            world.phone.contacts = null

            start()

            assertEquals(listOf(1L), found("qzxwvjk"))
            assertEquals(
                1,
                world.derived
                    .dao()
                    .knownContacts()
                    .size,
            )
        }

    @Test
    fun `access that returns brings the names back`() =
        runBlocking<Unit> {
            readInWithAName()
            world.phone.contactsAllowed = false
            start()
            world.phone.contactsAllowed = true

            start()

            assertEquals(listOf(1L), found("qzxwvjk"))
        }

    @Test
    fun `without the SMS role the names are forgotten all the same`() =
        runBlocking<Unit> {
            readInWithAName()
            world.phone.contactsAllowed = false
            world.phone.ready = false
            world.store.ready = false

            start()

            assertEquals(emptyList<KnownContactRow>(), world.derived.dao().knownContacts())
            assertEquals("in a byte of the file", false, holdsTheName())
        }

    @Test
    fun `a message sorted with a name and written after it was forgotten is written without it`() =
        runBlocking<Unit> {
            readInWithAName()
            world.beforeSort = {
                world.phone.contactsAllowed = false
                world.contacts.run()
            }

            world.arrive(storedSms(id = 3, address = phoneSender(1), dateMs = MADE_UP_TIME + 1_000))

            assertEquals(emptyList<Long>(), found("qzxwvjk"))
        }

    @Test
    fun `access withdrawn while the app is open leaves the name in no byte, with no restart`() =
        runBlocking<Unit> {
            readInWithAName()
            world.phone.contactsAllowed = false

            world.sync.onAppOpened()

            assertEquals("in a byte of the file", false, holdsTheName())
            assertNull(world.derived.dao().state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun `a death between forgetting and cleaning is made good when the app is next opened`() =
        runBlocking<Unit> {
            readInWithAName()
            world.phone.contactsAllowed = false
            // As the process leaves it: forgotten, and the clean still due.
            world.derived.dao().forgetContacts()
            world.restart()
            assertTrue("still on disk", holdsTheName())

            world.sync.onAppOpened()

            assertEquals("in a byte of the file", false, holdsTheName())
        }

    @Test
    fun `a removed or renamed contact's name leaves every byte at the next start`() =
        runBlocking<Unit> {
            val renamed = listOf(Contact(phoneSender(1), "Another Madeup"))
            listOf(emptyList(), renamed).forEachIndexed { index, contacts ->
                if (index > 0) world.reset()
                readInWithAName()
                world.phone.contacts = contacts

                start()

                assertEquals("change $index", false, holdsTheName())
            }
        }

    @Test
    fun `a changed name asks for the clean without cleaning there and then`() =
        runBlocking<Unit> {
            readInWithAName()
            world.phone.contacts = emptyList()

            world.sync.onAppOpened()

            assertNotNull(world.derived.dao().state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun `forgetting asks for the clean also when it finds nothing to clear`() =
        runBlocking<Unit> {
            started()

            world.derived.dao().forgetContacts()

            assertNotNull(world.derived.dao().state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun `a contact deleted while access was gone is noticed once it is back`() =
        runBlocking<Unit> {
            readInWithAName()
            world.phone.contactsAllowed = false
            start()
            world.phone.contacts = emptyList()
            world.phone.contactsAllowed = true
            val sorted = world.sorted

            start()

            assertEquals("every row, once", sorted + 2, world.sorted)
            start()
            assertEquals(sorted + 2, world.sorted)
        }

    @Test
    fun `a death after access returned still sorts the rows again`() =
        runBlocking<Unit> {
            readInWithAName()
            world.phone.contactsAllowed = false
            start()
            world.phone.contacts = emptyList()
            world.phone.contactsAllowed = true
            val sorted = world.sorted
            // Compared and not yet sorted again.
            world.contacts.run()

            start()

            assertEquals(sorted + 2, world.sorted)
        }

    @Test
    fun `where no name was forgotten nothing is sorted again when access returns`() =
        runBlocking<Unit> {
            started()
            world.phone.contactsAllowed = false
            start()
            world.phone.contactsAllowed = true
            val sorted = world.sorted

            start()

            assertEquals(sorted, world.sorted)
        }
}
