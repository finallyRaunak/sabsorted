// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A made-up group of picture messages that list this phone's own number, with decisions about it.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

internal val OWN = phoneSender(9)
internal val OWN_NUMBERS = mapOf(1 to OWN)

internal class Group(
    val world: SyncWorld,
) {
    private fun picture(id: Long) =
        storedMms(
            id = id,
            parties =
                listOf(
                    Party(PartyRole.FROM, phoneSender(1)),
                    Party(PartyRole.TO, OWN),
                    Party(PartyRole.TO, phoneSender(2)),
                ),
            dateMs = MADE_UP_TIME + id * 1_000,
            parts = listOf(textPart(0, "Made-up picture note $id.")),
        )

    val binned = picture(1)
    val starred = picture(2)
    val plain = picture(3)
    val sms = storedSms(id = 4, address = phoneSender(3), dateMs = MADE_UP_TIME + 4_000)

    private fun chatKey(
        message: StoredMessage,
        own: List<String>,
    ) = KeyMaker(world.phone, OwnNumbers(own)).chatKey(message, null)

    val before = chatKey(binned, emptyList())
    val after = chatKey(binned, listOf(OWN))

    /** The print made before the number was known, which what is stored keeps. */
    fun exact(message: StoredMessage) = printsOf(message, OwnNumbers()).exact

    suspend fun fill() {
        listOf(binned, starred, plain, sms).forEach { world.store.add(it) }
        world.import.run()
        world.decisions.setPinned(before, true)
        world.decisions.setGroupMuted(before, true)
        world.decisions.moveToBin(listOf(world.handle(binned)))
        world.decisions.setStarred(world.handle(starred), true)
        world.catchUp.run()
    }

    suspend fun chat(key: String) =
        world.user
            .dao()
            .chatDecisions(listOf(key))
            .singleOrNull()

    /** Everything follows the known number, and nothing the person decided is gone. */
    suspend fun assertFollowed(case: String) {
        assertEquals(case, OWN_NUMBERS, world.ownNumbersKnown())
        assertNotNull(case, chat(after)?.pinnedAt)
        assertNotNull(case, chat(after)?.mutedAt)
        assertNull(case, chat(before)?.pinnedAt)
        assertNull(case, chat(before)?.mutedAt)
        listOf(binned, starred, plain).forEach {
            val row = world.rowOf(it.ref)
            assertEquals(case, after, row.chatKey)
            assertEquals(case, exact(it), row.exactPrint)
        }
        assertEquals(case, exact(binned), world.noteAt(binned.ref)?.exactPrint)
        assertNotNull(case, world.noteAt(binned.ref)?.binAt)
        assertNotNull(case, world.noteAt(starred.ref)?.starredAt)
        assertEquals(case, exact(starred), world.noteAt(starred.ref)?.exactPrint)
        assertEquals(case, MessagePlace.BIN, world.rowOf(binned.ref).placement)
        assertEquals(case, MessagePlace.INBOX, world.rowOf(starred.ref).placement)
    }
}
