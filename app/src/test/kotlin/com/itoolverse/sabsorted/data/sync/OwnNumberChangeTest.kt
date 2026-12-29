// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

internal suspend fun SyncWorld.ownNumbersKnown() = phoneState.state.first().ownNumbers

class OwnNumberChangeTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun filled() = Group(world).also { it.fill() }

    private suspend fun lastChange() = checkNotNull(world.user.dao().info()).lastChange

    @Test
    fun `pins, mutes and notes follow a number that becomes known`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            group.assertFollowed("first known")
        }

    @Test
    fun `asked again, nothing is written`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS
            world.ownNumbers.run()
            val changes = lastChange()

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())
            // Also when the numbers were not saved as known and all is gone through again.
            world.phoneState.forgetOwnNumbers()
            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertEquals(changes, lastChange())
            group.assertFollowed("again")
        }

    @Test
    fun `a phone that tells no number takes none away`() =
        runBlocking<Unit> {
            filled()
            world.reported = OWN_NUMBERS
            world.ownNumbers.run()

            for (told in listOf(null, emptyMap(), mapOf(1 to " "))) {
                world.reported = told
                assertEquals(PassEnd.CLEAN, world.ownNumbers.run())
                assertEquals(OWN_NUMBERS, world.ownNumbersKnown())
            }
        }

    @Test
    fun `numbers that cannot be saved are not taken as known, and the next run ends the work`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS
            world.phoneState.writable = false

            assertEquals(PassEnd.FAILED, world.ownNumbers.run())
            assertEquals(emptyMap<Int, String>(), world.ownNumbersKnown())

            world.phoneState.writable = true
            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())
            group.assertFollowed("second run")
        }

    @Test
    fun `without access nothing is changed`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS
            world.store.ready = false

            assertEquals(PassEnd.NO_ACCESS, world.ownNumbers.run())

            assertEquals(emptyMap<Int, String>(), world.ownNumbersKnown())
            assertNotNull(group.chat(group.before)?.pinnedAt)
        }

    @Test
    fun `notes follow also while derived db holds no rows`() =
        runBlocking<Unit> {
            val group = filled()
            world.loseDerived()
            world.reported = OWN_NUMBERS

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            assertEquals(group.exact(group.binned), world.noteAt(group.binned.ref)?.exactPrint)
            assertNotNull(group.chat(group.after)?.pinnedAt)
            world.import.run()
            assertEquals(MessagePlace.BIN, world.rowOf(group.binned.ref).placement)
        }

    @Test
    fun `a replaced number keeps the marks of the old chat and adds them to the new one`() =
        runBlocking<Unit> {
            val group = filled()
            world.reported = OWN_NUMBERS
            world.ownNumbers.run()
            world.reported = mapOf(1 to phoneSender(8))

            assertEquals(PassEnd.CLEAN, world.ownNumbers.run())

            // The old number is a member like any other now, and the chat is the one with it.
            val row = world.rowOf(group.plain.ref)
            assertEquals(group.before, row.chatKey)
            assertNotNull(group.chat(group.before)?.pinnedAt)
            assertNotNull(group.chat(group.after)?.pinnedAt)
            val print = printsOf(group.binned, OwnNumbers(listOf(phoneSender(8)))).exact
            assertEquals(print, world.noteAt(group.binned.ref)?.exactPrint)
            assertEquals(MessagePlace.BIN, world.rowOf(group.binned.ref).placement)
        }
}
