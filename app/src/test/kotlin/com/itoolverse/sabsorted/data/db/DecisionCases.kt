// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Every act of a person, on one made-up inbox, with what has to be there afterwards.

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.SpamRule
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** The inbox the acts are about. */
internal class Inbox(
    val world: KeeperWorld,
) {
    val first = world.message(1, sender = 1)
    val second = world.message(2, sender = 1)
    val other = world.message(3, sender = 2)
    val third = world.message(4, sender = 3)

    fun chat(sender: Int) = world.key(sender)

    /** Read in, with one message binned, one chat in Spam and one word rule. */
    suspend fun fill() {
        assertEquals(ImportEnd.FINISHED, world.import.run())
        done(world.repo.moveToBin(listOf(world.handle(second))))
        done(world.repo.markSpam(chat(3)))
        done(world.repo.addWordRule(listOf("quartz")))
    }

    fun done(decided: Decided) = assertEquals(DecisionOutcome.DONE, decided.outcome)

    /** The word rule as a list would show it. */
    suspend fun shownWordRule(): SpamRule {
        val row = liveSpamRules().single { it.ruleType == SpamRuleType.WORDS }
        return SpamRule(row.id, null, listOf(row.value), row.createdAt)
    }

    suspend fun liveSpamRules() =
        checkNotNull(world.keeper.user { it.dao().spamRules() }).filter { it.removedAt == null }

    suspend fun listed(list: SenderList) =
        checkNotNull(world.keeper.user { database -> database.dao().senderRules() })
            .filter { it.list == list && it.removedAt == null }
            .map { it.senderKey }

    suspend fun chatDecision(sender: Int) =
        checkNotNull(world.keeper.user { it.dao().chatDecisions(listOf(chat(sender))) }).singleOrNull()
}

/**
 * [arrange] puts the inbox in the state the act is about, while both databases are well. [prepare] makes what
 * the act needs, of user.db alone, and returns the act. [kept] is asked once derived.db has been built again.
 */
internal class DecisionCase(
    val name: String,
    val prepare: suspend Inbox.() -> suspend () -> DecisionOutcome,
    val arrange: suspend Inbox.() -> Unit = {},
    val kept: suspend Inbox.() -> Unit,
)

private fun act(
    name: String,
    act: suspend Inbox.() -> Decided,
    kept: suspend Inbox.() -> Unit,
) = DecisionCase(name, { { act().outcome } }, kept = kept)

/**
 * [marked] was said not to be spam, and after that a word rule was made that catches it. Said again, the act
 * has to stand above that rule.
 */
private suspend fun Inbox.caughtAgain(
    marked: suspend Inbox.() -> Unit,
    messages: List<StoredMessage>,
) {
    marked()
    done(world.repo.notSpam(messages.map(world::handle)))
    world.phone.now += 1_000
    done(world.repo.addWordRule(listOf("note")))
    world.sortAgain(*messages.map { it.ref.id }.toLongArray())
}

private suspend fun Inbox.standsAboveTheWordRule(id: Long) {
    val rule = liveSpamRules().single { it.value == "note" }
    assertTrue(checkNotNull(world.noteAt(id)?.notSpamAt) > rule.createdAt)
}

internal val DECISION_CASES: List<DecisionCase> =
    listOf(
        act("star", { world.repo.setStarred(world.handle(other), true) }) {
            assertNotNull(world.noteAt(3)?.starredAt)
        },
        act("move with a choice for later", { world.repo.moveTo(world.handle(other), Category.MONEY, true) }) {
            assertEquals(Category.MONEY, world.noteAt(3)?.correctedCategory)
            assertEquals(Category.MONEY, world.rowOf(3).category)
            val corrections = checkNotNull(world.keeper.user { it.dao().corrections() })
            assertEquals(1, corrections.count { it.removedAt == null })
        },
        act("archive", { world.repo.setArchived(chat(1), true) }) {
            assertNotNull(world.noteAt(1)?.archivedAt)
            assertEquals(MessagePlace.ARCHIVE, world.rowOf(1).placement)
        },
        act("bin", { world.repo.moveToBin(listOf(world.handle(first), world.handle(other))) }) {
            assertEquals(MessagePlace.BIN, world.rowOf(1).placement)
            assertEquals(MessagePlace.BIN, world.rowOf(3).placement)
        },
        act("take out of the bin", { world.repo.takeOutOfBin(listOf(world.handle(second))) }) {
            assertNull(world.noteAt(2)?.binAt)
            assertEquals(MessagePlace.INBOX, world.rowOf(2).placement)
        },
        act("mark as spam", { world.repo.markSpam(chat(2)) }) {
            assertEquals(MessagePlace.SPAM, world.rowOf(3).placement)
            assertTrue(liveSpamRules().any { it.ruleType == SpamRuleType.SENDER && it.value == chat(2) })
        },
        act("not spam", { world.repo.notSpam(listOf(world.handle(third))) }) {
            assertEquals(MessagePlace.INBOX, world.rowOf(4).placement)
            assertTrue(liveSpamRules().none { it.value == chat(3) })
        },
        DecisionCase(
            "not spam again for a message a newer word rule catches",
            { suspend { world.repo.notSpam(listOf(world.handle(third))).outcome } },
            arrange = { caughtAgain({}, listOf(third)) },
        ) {
            standsAboveTheWordRule(4)
            assertEquals(MessagePlace.INBOX, world.rowOf(4).placement)
        },
        DecisionCase(
            "not spam again for every message of a chat",
            { suspend { world.repo.notSpam(listOf(world.handle(first), world.handle(second))).outcome } },
            arrange = { caughtAgain({ done(world.repo.markSpam(chat(1))) }, listOf(first, second)) },
        ) {
            standsAboveTheWordRule(1)
            standsAboveTheWordRule(2)
            assertEquals(MessagePlace.INBOX, world.rowOf(1).placement)
            assertEquals(MessagePlace.BIN, world.rowOf(2).placement)
        },
        act("block", { world.repo.setOnList(chat(2), SenderList.BLOCKED, true) }) {
            assertEquals(listOf(chat(2)), listed(SenderList.BLOCKED))
            assertEquals(MessagePlace.BLOCKED, world.rowOf(3).placement)
        },
        act("mute a group", { world.repo.setGroupMuted(chat(1), true) }) {
            assertNotNull(chatDecision(1)?.mutedAt)
        },
        act("pin", { world.repo.setPinned(chat(1), true) }) {
            assertNotNull(chatDecision(1)?.pinnedAt)
        },
        act("add a word rule", { world.repo.addWordRule(listOf("marble")) }) {
            assertEquals(2, liveSpamRules().count { it.ruleType == SpamRuleType.WORDS })
        },
        DecisionCase(
            "remove a rule",
            {
                val rule = shownWordRule()
                suspend { world.repo.removeSpamRule(rule).outcome }
            },
        ) {
            assertTrue(liveSpamRules().none { it.ruleType == SpamRuleType.WORDS })
        },
        DecisionCase(
            "undo",
            {
                val pinned = world.repo.setPinned(chat(1), true)
                suspend { world.repo.undo(checkNotNull(pinned.undo)) }
            },
        ) {
            assertNull(chatDecision(1)?.pinnedAt)
        },
    )

/** Reads in again what a lost derived.db no longer holds, and places the rows. */
internal suspend fun KeeperWorld.rebuild() {
    assertEquals(ImportEnd.FINISHED, import.run())
    catchUp.run()
    assertEquals(4, rows().size)
}
