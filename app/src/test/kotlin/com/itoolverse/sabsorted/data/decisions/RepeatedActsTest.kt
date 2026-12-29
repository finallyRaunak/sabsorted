// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.repository.Undo
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** An act that is made a second time ends as if it had been made once. */
class RepeatedActsTest {
    @get:Rule val world = DecisionWorld()

    private val repo get() = world.repo

    private suspend fun ready() =
        world.receive(storedSms(id = 1, body = "Made-up test message.")).also {
            world.seed()
            world.catchUp.run()
        }

    private suspend fun corrections() =
        world.user
            .dao()
            .corrections()
            .map { Triple(it.category, it.createdAt, it.removedAt) }

    @Test
    fun aChoiceForLaterMessagesMadeTwiceIsOneChoice() =
        runBlocking {
            val message = world.handle(ready())
            repo.moveTo(message, Category.MONEY, true)
            val once = corrections()
            world.phone.now += 1_000

            val again = repo.moveTo(message, Category.MONEY, true)

            assertEquals(once, corrections())
            assertNull(again.undo)
        }

    @Test
    fun notSpamSaidTwiceKeepsTheTimeOfTheFirst() =
        runBlocking {
            val ref = ready()
            repo.markSpam(world.rowOf(ref).chatKey)
            world.phone.now += 1_000
            repo.notSpam(listOf(world.handle(ref)))
            val once = world.noteAt(ref)?.notSpamAt
            world.phone.now += 1_000

            val again = repo.notSpam(listOf(world.handle(ref)))

            assertEquals(once, world.noteAt(ref)?.notSpamAt)
            assertNull(again.undo)
        }

    @Test
    fun anUndoMadeTwiceStillSaysThatAWordRuleIsBack() =
        runBlocking {
            ready()
            repo.addWordRule(listOf("quartz"))
            val rule =
                repo
                    .spamRules()
                    .filterNotNull()
                    .first()
                    .single()
            val removed: Undo = checkNotNull(repo.removeSpamRule(rule).undo)

            assertTrue(world.writer.undo(removed))

            assertTrue(world.writer.undo(removed))
            assertNull(
                world.user
                    .dao()
                    .spamRules()
                    .single()
                    .removedAt,
            )
        }
}
