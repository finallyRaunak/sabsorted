// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Rows that a pass or a contact comparison marked are sorted again without a new start of the app. */
class SortAfterPassTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun readInAndRenameAContact() {
        world.store.add(storedSms(id = 1, address = phoneSender(1)))
        world.import.run()
        world.phone.contacts = listOf(Contact(phoneSender(1), "Made-up name"))
        world.sorted = 0
    }

    @Test
    fun `a changed contact's messages are sorted again when the app is opened`() =
        runBlocking<Unit> {
            readInAndRenameAContact()

            assertEquals(PassEnd.CLEAN, world.sync.onAppOpened())

            assertEquals(1, world.sorted)
            assertEquals(listOf(RULE_VERSION), world.rows().map { it.ruleVersion })
        }

    @Test
    fun `rows marked before an outside change are sorted again after its pass`() =
        runBlocking<Unit> {
            readInAndRenameAContact()
            world.contacts.run()

            assertEquals(PassEnd.CLEAN, world.sync.onStoreChanged())

            assertEquals(listOf(RULE_VERSION), world.rows().map { it.ruleVersion })
        }
}
