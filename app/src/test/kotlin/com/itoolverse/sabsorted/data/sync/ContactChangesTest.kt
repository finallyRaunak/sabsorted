// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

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
}
