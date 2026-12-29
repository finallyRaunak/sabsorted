// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A first import on files that hold a few decisions already, ended at a chosen step and run again.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import java.time.Instant
import java.time.ZoneOffset

private const val AT = 1_767_225_600_000L
private const val START = "start"

// One result for every message, so that a step costs little: the sorter is not what is tested.
private val madeUpResult: SortResult by lazy {
    val message = IncomingMessage(null, "Made-up.", Instant.EPOCH, ZoneOffset.UTC)
    MessageSorter().sort(message, SenderFacts())
}

/** The star is on a message that moved to a new id, and the bin entry on one of two equal messages. */
internal class ImportCase(
    private val world: SyncWorld,
    private val count: Long,
) {
    private var star = 0L
    private var bin = 0L

    private fun message(id: Long): StoredMessage {
        // The two newest but one are equal.
        val of = if (id == count - 2) count - 1 else id
        // A number without its country code, so that a country is written to a note.
        val address = if (id == 2L) phoneSender(2).removePrefix("+91") else phoneSender(1)
        val body = "Made-up line $of."
        return storedSms(id = id, address = address, body = body, dateMs = AT + of, subId = 1)
    }

    suspend fun prepare() {
        world.parser = { _, _ -> madeUpResult }
        world.phone.countries = mapOf(1 to "IN")
        (1L..count).forEach { world.store.add(message(it)) }
        star = world.addNote(message(3), providerId = count + 7) { it.copy(starredAt = 1) }
        bin = world.addNote(message(count - 1), providerId = null) { it.copy(binAt = 2, identicalCount = 2) }
        // Both files are made before the start is kept, so that each run from it does the same.
        world.derived.dao().count()
        world.keep(START)
    }

    fun again() = world.back(START)

    suspend fun check(what: String) {
        val rows = world.rows()
        assertEquals("$what: one row each", (1L..count).toList(), rows.map { it.providerId }.sorted())
        val prints = (1L..count).map { world.exactOf(message(it)) }
        assertEquals("$what: the rows of the store", prints, rows.sortedBy { it.providerId }.map { it.exactPrint })
        assertEquals("$what: the star", 3L, world.noteById(star).providerId)
        assertEquals("$what: the bin entry", count - 2, world.noteById(bin).providerId)
        val binned = rows.filter { it.placement == MessagePlace.BIN }.map { it.providerId }
        assertEquals("$what: one message binned", listOf(count - 2), binned)
        assertNotNull("$what: finished", world.derived.dao().state(SyncKey.IMPORT_FINISHED))
        assertNotNull(
            "$what: imported",
            world.user
                .dao()
                .info()
                ?.importedAt,
        )
        assertEquals("$what: a country", "IN", world.noteAt(message(2).ref)?.country)
        assertEquals("$what: sorted", Category.GENERAL, rows.first().ruleCategory)
    }

    /** Dies at [step], starts anew on the same files and checks what a new run makes of them. */
    suspend fun dieAt(step: Int) {
        again()
        world.driver.dieAt = step
        world.import.run()
        check(world.driver.died) { "no death at step $step" }
        world.restart()
        assertEquals("step $step", ImportEnd.FINISHED, world.import.run())
        check("step $step")
    }

    /**
     * Ends the run at the [at]th call of the store, by a death or by an answer that it failed, then runs it
     * again. False when the run made fewer calls.
     */
    suspend fun breakAtStoreCall(
        at: Int,
        dies: Boolean,
    ): Boolean {
        again()
        var calls = 0
        world.store.onCall = {
            if (++calls == at) {
                if (dies) throw Died() else world.store.failNext = 1
            }
        }
        world.import.run()
        world.store.onCall = {}
        world.store.failNext = 0
        world.restart()
        assertEquals("store call $at", ImportEnd.FINISHED, world.import.run())
        check("store call $at")
        return calls >= at
    }

    /** The statements of a run that does not die, in their order. */
    suspend fun statements(): List<String> {
        again()
        val seen = mutableListOf<String>()
        world.driver.onStep = { _, sql -> seen += sql }
        val before = world.driver.steps
        assertEquals(ImportEnd.FINISHED, world.import.run())
        world.driver.onStep = { _, _ -> }
        check(before == 0) { "statements ran before the import" }
        check("no death")
        return seen
    }
}
