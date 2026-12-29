// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.sync.ImportEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

class NotSpamAgainTest {
    @get:Rule val world = KeeperWorld()

    @Test
    fun saidAgainWhileTheIndexIsGoneItStandsAboveAWordRuleMadeSince() =
        runBlocking {
            val message = world.message(1)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            assertEquals(DecisionOutcome.DONE, world.repo.markSpam(world.key(1)).outcome)
            assertEquals(DecisionOutcome.DONE, world.repo.notSpam(listOf(world.handle(message))).outcome)
            world.phone.now += 1_000
            assertEquals(DecisionOutcome.DONE, world.repo.addWordRule(listOf("note")).outcome)
            world.sortAgain(1)
            assertEquals(MessagePlace.SPAM, world.rowOf(1).placement)
            world.loseDerived()

            val again = world.repo.notSpam(listOf(world.handle(message)))

            assertEquals(DecisionOutcome.DONE, again.outcome)
            assertNotNull(again.undo)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            world.catchUp.run()
            assertEquals(MessagePlace.INBOX, world.rowOf(1).placement)
        }
}
