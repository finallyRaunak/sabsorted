// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A made-up phone with 300 messages and every kind of decision, and what has to hold of it after a start.

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.Undo
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

private const val SENDERS = 12
private const val SMS = 290
private val ARRIVING = listOf(1, 2, 3, 6)
private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

/** Where one message is listed and what it shows. */
internal data class Spot(
    val placement: MessagePlace,
    val category: Category?,
    val reason: Reason?,
    val chatKey: String,
    val warnings: String,
)

internal class DecidedPhone(
    private val world: KeeperWorld,
) {
    private lateinit var binUndo: Undo
    private lateinit var spamUndo: Undo
    private lateinit var before: Map<MessageRef, Spot>
    private lateinit var decisions: List<String>

    private fun senderOf(id: Long) = (id % SENDERS).toInt()

    /** The newest message of [sender] among those there at first. */
    private suspend fun newestOf(sender: Int): StoredMessage {
        val id = (SMS downTo 1).first { senderOf(it.toLong()) == sender }
        return checkNotNull(world.lateMessage(id.toLong()))
    }

    private fun group(id: Long) =
        storedMms(
            id = id,
            parties = listOf(Party(PartyRole.FROM, phoneSender(20)), Party(PartyRole.TO, phoneSender(21))),
            dateMs = MADE_UP_TIME + id * MINUTE,
        ).also { world.store.add(it) }

    private fun done(decided: Decided): Undo? {
        assertEquals(DecisionOutcome.DONE, decided.outcome)
        return decided.undo
    }

    suspend fun fill() {
        (1L..SMS).forEach {
            val words = if (it % 29 == 0L) " quartz" else ""
            world.message(it, senderOf(it), "Made-up note $it$words.")
        }
        (1L..10L).forEach { group(it) }
        assertEquals(ImportEnd.FINISHED, world.import.run())
        // Half of the messages are newer than the choices for a sender.
        world.phone.now = MADE_UP_TIME + SMS / 2 * MINUTE
        decide()
        // These arrive after the choices. Those of the marked chat are held by the rule for the sender alone.
        // None is of the archived chat, which a new message would bring back.
        (SMS + 1L..SMS + 24L).forEach {
            world.message(it, ARRIVING[(it % ARRIVING.size).toInt()])
            world.sync.onMessageStored(world.ref(it))
        }
        world.rebuild.run()
        before = spots()
        decisions = decisionsNow()
        val places = before.values.map { it.placement }
        assertTrue(places.toSet().containsAll(MessagePlace.entries))
        // What happens to derived.db from here on is later than every message and rule.
        world.phone.now = MADE_UP_TIME + 30 * DAY
    }

    private suspend fun decide() {
        val repo = world.repo
        done(repo.setStarred(world.handle(newestOf(1)), true))
        done(repo.moveTo(world.handle(newestOf(2)), Category.MONEY, false))
        done(repo.moveTo(world.handle(newestOf(3)), Category.OFFERS, true))
        done(repo.setOnList(world.key(4), SenderList.TRUSTED, true))
        done(repo.setOnList(world.key(5), SenderList.BLOCKED, true))
        spamUndo = checkNotNull(done(repo.markSpam(world.key(6))))
        done(repo.markSpam(world.key(7)))
        done(repo.notSpam(listOf(world.handle(newestOf(7)))))
        done(repo.addWordRule(listOf("quartz")))
        done(repo.setArchived(world.key(8), true))
        val binned = listOf(world.handle(newestOf(9)), world.handle(newestOf(10)))
        binUndo = checkNotNull(done(repo.moveToBin(binned)))
        val groupKey = world.rows().first { it.kind.name == "MMS" }.chatKey
        done(repo.setPinned(groupKey, true))
        done(repo.setGroupMuted(groupKey, true))
    }

    private suspend fun spots() =
        world.rows().associate {
            MessageRef(it.kind, it.providerId) to Spot(it.placement, it.category, it.reason, it.chatKey, it.warnings)
        }

    /** Each decision as user.db holds it, without what only counts changes. */
    private suspend fun decisionsNow(): List<String> =
        checkNotNull(
            world.keeper.user { database ->
                val dao = database.dao()
                val notes =
                    dao.notesById((1L..1_000L).toList()).map {
                        val marks = "${it.starredAt} ${it.archivedAt} ${it.binAt} ${it.correctedCategory}"
                        "${it.id} ${it.providerId} $marks ${it.markedSpamAt} ${it.notSpamAt}"
                    }
                notes +
                    dao.senderRules().map { "${it.senderKey} ${it.list} ${it.createdAt} ${it.removedAt}" }.sorted() +
                    dao.corrections().map { "${it.senderKey} ${it.category} ${it.createdAt} ${it.removedAt}" } +
                    dao.spamRules().map { "${it.id} ${it.createdAt} ${it.removedAt}" } +
                    dao.allChatDecisions().map { "${it.chatKey} ${it.pinnedAt} ${it.mutedAt}" }
            },
        )

    /** Starts, lets the import that is asked for run, and starts again. */
    suspend fun start() {
        val first = world.startup.run()
        assertEquals(emptySet<Any>(), first.failed)
        if (first.isImportDue) {
            assertEquals(ImportEnd.FINISHED, world.import.run())
            assertEquals(emptySet<Any>(), world.startup.run().failed)
        }
        assertEquals(SMS + 34, world.rows().size)
    }

    /** Every message where it was and in its category, and every decision there. */
    suspend fun assertAsBefore() {
        assertEquals(before, spots())
        assertEquals(decisions, decisionsNow())
    }

    /**
     * As [assertAsBefore], but for what DATA-12 asks after a loss: a rule made before the loss leaves older
     * messages alone, so what only a rule held in Spam shows again. Nothing moves the other way.
     */
    suspend fun assertAsBeforeTheLoss() {
        val now = spots()
        assertEquals(before.keys, now.keys)
        var shownAgain = 0
        before.forEach { (ref, was) ->
            val spot = checkNotNull(now[ref])
            assertEquals("$ref", was.category, spot.category)
            assertEquals("$ref", was.chatKey, spot.chatKey)
            assertEquals("$ref", was.warnings, spot.warnings)
            if (was.reason == Reason.USER_SPAM_RULE) {
                // In the archive where the chat was archived, else in the inbox.
                assertTrue("$ref", spot.placement == MessagePlace.INBOX || spot.placement == MessagePlace.ARCHIVE)
                shownAgain++
            } else {
                assertEquals("$ref", was.placement, spot.placement)
            }
        }
        assertTrue("some were held by a rule alone", shownAgain > 0)
        assertEquals(decisions, decisionsNow())
    }

    suspend fun assertUndoStillWorks() {
        val binned = listOf(newestOf(9).ref, newestOf(10).ref)
        assertEquals(DecisionOutcome.DONE, world.repo.undo(binUndo))
        assertEquals(List(2) { MessagePlace.INBOX }, binned.map { checkNotNull(spots()[it]).placement })
        val marked = newestOf(6).ref
        assertEquals(MessagePlace.SPAM, checkNotNull(spots()[marked]).placement)
        assertEquals(DecisionOutcome.DONE, world.repo.undo(spamUndo))
        assertEquals(MessagePlace.INBOX, checkNotNull(spots()[marked]).placement)
    }
}
