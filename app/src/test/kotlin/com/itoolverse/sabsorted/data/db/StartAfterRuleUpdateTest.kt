// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.StartStep
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.RuleTrial
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class StartAfterRuleUpdateTest {
    @get:Rule
    val world = KeeperWorld()

    @Test
    fun `newer rules - a start sorts again and moves nothing`() =
        runBlocking<Unit> {
            val phone = DecidedPhone(world)
            phone.fill()
            // As after an update of the app: every row is of an older version.
            val chats = world.rows().map { it.chatKey }.distinct()
            world.keeper.derived { it.dao().markStale(emptyList(), chats) }
            var sorted = 0
            world.beforeSort = { sorted++ }

            phone.start()

            assertEquals(world.rows().size, sorted)
            assertEquals(listOf(RULE_VERSION), world.rows().map { it.ruleVersion }.distinct())
            phone.assertAsBefore()
            phone.assertUndoStillWorks()
        }

    // The person marks the sender and a word. Later messages of that sender show: the rule for the sender does
    // not act while a SIM of another country is in, and the one for words catches them only by a newer parser.
    @Test
    fun `newer rules - a showing message that two rules of the person match stays`() =
        runBlocking<Unit> {
            world.phone.countries = mapOf(1 to "GB")

            fun local(id: Long) =
                storedSms(
                    id = id,
                    address = LOCAL_NUMBER,
                    body = "Made-up quartz note $id.",
                    dateMs = MADE_UP_TIME + id * 1_000,
                    // No SIM says the country of these, so their sender is a guess.
                    subId = NO_SUCH_SIM,
                ).also { world.store.add(it) }
            local(1)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            world.tries = { _, _, _ -> RuleTrial.NOT_MATCHED }
            world.phone.now = MADE_UP_TIME + 1_500
            assertEquals(DecisionOutcome.DONE, world.repo.markSpam(world.rows().single().chatKey).outcome)
            assertEquals(DecisionOutcome.DONE, world.repo.addWordRule(listOf("quartz")).outcome)
            (2L..LAST).forEach { world.sync.onMessageStored(local(it).ref) }
            // The SIM of another country goes, and the rules could now reach these.
            world.phone.countries = emptyMap()
            assertEquals(emptySet<StartStep>(), world.startup.run().failed)
            assertShowing("before the update")

            world.tries = { _, _, _ -> RuleTrial.CAUGHT }
            world.keeper.derived { it.dao().markStale(emptyList(), world.rows().map { row -> row.chatKey }) }
            assertEquals(emptySet<StartStep>(), world.startup.run().failed)

            assertShowing("after the update")
            assertEquals(List(LAST.toInt()) { RULE_VERSION }, world.rows().map { it.ruleVersion })
        }

    // The first has the person's own mark; the others came after it.
    private suspend fun assertShowing(case: String) =
        assertEquals(
            case,
            listOf(MessagePlace.SPAM) + List(LAST.toInt() - 1) { MessagePlace.INBOX },
            world.rows().sortedBy { it.providerId }.map { it.placement },
        )

    private companion object {
        const val LAST = 4L
        const val LOCAL_NUMBER = "5550000031"
        const val NO_SUCH_SIM = 9
    }
}
