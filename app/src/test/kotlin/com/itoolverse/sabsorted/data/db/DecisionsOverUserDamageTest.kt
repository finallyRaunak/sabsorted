// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

private const val SHARES = 6

/**
 * Damage in user.db at each statement an act asks of it, one at a time: the act answers that it is done exactly
 * when its decision is in the user.db that stays: the one the act was made on, or the new one that took its
 * place. No catch-up follows, so that no later damage is met. Every
 * [SHARES]th case from [share] on, so that each class stays quick.
 */
abstract class DecisionsOverUserDamage(
    private val share: Int,
) {
    @get:Rule val world = KeeperWorld()

    @Test
    fun anActIsDoneExactlyWhenItsDecisionIsInTheUserDbThatStays() {
        runBlocking {
            val inbox = Inbox(world)
            inbox.fill()
            val saved = world.save()
            DECISION_CASES.filterIndexed { index, _ -> index % SHARES == share }.forEach { case ->
                val prepared =
                    suspend {
                        world.restore(saved)
                        world.phone.now = MADE_UP_TIME
                        case.arrange(inbox)
                        world.stopCatchUp()
                        case.prepare(inbox)
                    }
                val dry = prepared()
                val before = inbox.userData()
                val start = world.faults.stepsOf(USER)
                assertEquals(case.name, DecisionOutcome.DONE, dry())
                val statements = world.faults.stepsOf(USER) - start
                val expected = inbox.userData()
                assertNotEquals(case.name, before, expected)
                // What a user.db that replaced a damaged one holds when the act was made on it.
                val onNew = prepared()
                world.replace(USER)
                val empty = inbox.userData()
                onNew()
                val inNew = inbox.userData()

                (1..statements).forEach { step ->
                    val act = prepared()
                    world.faults.damage(USER, step)
                    val outcome = act()
                    world.faults.free(USER)
                    val stays = inbox.userData()
                    // An act that has nothing to write in a new user.db may say either there: nothing is lost by
                    // "done", and nothing was changed.
                    if (inNew == empty && stays == empty) return@forEach
                    val isThere = stays == expected || stays == inNew
                    assertEquals("${case.name}, step $step: $outcome", isThere, outcome == DecisionOutcome.DONE)
                }
            }
        }
    }

    // Everything the person decided, as user.db holds it now.
    private suspend fun Inbox.userData(): String =
        checkNotNull(
            world.keeper.user { database ->
                val dao = database.dao()
                val notes =
                    dao.notesById((1L..20L).toList()).map {
                        listOf(it.providerId, it.starredAt, it.correctedCategory, it.archivedAt) +
                            listOf(it.binAt, it.markedSpamAt, it.notSpamAt)
                    }
                val chats =
                    dao.chatDecisions((1..3).map(::chat)).map { listOf(it.chatKey, it.pinnedAt, it.mutedAt) }
                val senders = dao.senderRules().map { listOf(it.senderKey, it.list, it.createdAt, it.removedAt) }
                val corrections =
                    dao.corrections().map { listOf(it.senderKey, it.category, it.createdAt, it.removedAt) }
                val spam = dao.spamRules().map { listOf(it.ruleType, it.value, it.createdAt, it.removedAt) }
                listOf(notes, chats, senders, corrections, spam)
                    .joinToString("\n") { rows -> rows.map { it.toString() }.sorted().toString() }
            },
        )
}

class DecisionsOverUserDamageTest : DecisionsOverUserDamage(share = 0)

class DecisionsOverUserDamageSecondTest : DecisionsOverUserDamage(share = 1)

class DecisionsOverUserDamageThirdTest : DecisionsOverUserDamage(share = 2)

class DecisionsOverUserDamageFourthTest : DecisionsOverUserDamage(share = 3)

class DecisionsOverUserDamageFifthTest : DecisionsOverUserDamage(share = 4)

class DecisionsOverUserDamageSixthTest : DecisionsOverUserDamage(share = 5)
