// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val MANY = 1_203

/** A number without its country code, so that its key is made with India assumed. */
private const val LOCAL = "5550000001"
private const val OTHER_LOCAL = "5550000002"

/** Which messages a rule made earlier may still move (RULE-51), and the passes over every row. */
class HeldRowsTest {
    @get:Rule val world = DecisionWorld()

    private val repo get() = world.repo
    private val abroad = mapOf(1 to "GB")
    private val home = mapOf(1 to "IN")

    private fun sms(
        id: Long,
        from: String = LOCAL,
    ) = storedSms(id = id, address = from, body = "Made-up test message $id.")

    private suspend fun ready(countries: Map<Int, String> = emptyMap()) {
        world.seed()
        world.phone.countries = countries
        world.catchUp.run()
    }

    private suspend fun chatOf(ref: MessageRef) = world.rowOf(ref).chatKey

    private suspend fun keyOf(ref: MessageRef) = checkNotNull(world.rowOf(ref).senderKey)

    /** Marks a first message as spam while a foreign SIM is in, and gives a later one, which shows. */
    private suspend fun markedThenShowing(): Pair<MessageRef, MessageRef> {
        ready(abroad)
        val first = world.arrive(sms(1))
        repo.markSpam(chatOf(first))
        val later = world.arrive(sms(2))
        assertEquals(MessagePlace.INBOX, world.placeOf(later))
        return first to later
    }

    private suspend fun simCountries(countries: Map<Int, String>) {
        world.phone.countries = countries
        world.catchUp.run()
    }

    @Test
    fun takingTheForeignSimOutMovesNoShowingMessageToSpam() =
        runBlocking {
            val (first, later) = markedThenShowing()

            simCountries(home)

            assertEquals(MessagePlace.SPAM, world.placeOf(first))
            assertEquals(MessagePlace.INBOX, world.placeOf(later))
            repo.setStarred(world.handle(later), true)
            world.catchUp.recomputeAll()
            assertEquals(MessagePlace.INBOX, world.placeOf(later))
            simCountries(abroad)
            simCountries(home)
            assertEquals(MessagePlace.INBOX, world.placeOf(later))
        }

    @Test
    fun aRowSortedBeforeItsSenderRuleIsNotMovedByAPassEither() =
        runBlocking {
            ready(abroad)
            val old = world.arrive(sms(1))
            val other = world.arrive(sms(2))
            val rule = SpamRuleRow(0, SpamRuleType.SENDER, keyOf(old), 1, null, world.nextChange())
            world.user.dao().upsertSpamRule(rule)
            world.catchUp.run()

            simCountries(home)

            assertEquals(MessagePlace.INBOX, world.placeOf(old))
            assertEquals(MessagePlace.INBOX, world.placeOf(other))
        }

    @Test
    fun aRuleChangedAfterAMessageWasHeldMovesIt() =
        runBlocking {
            val (_, later) = markedThenShowing()
            simCountries(home)

            val rule =
                world.user
                    .dao()
                    .spamRules()
                    .single()
            val again = SpamRuleRow(rule.id, rule.ruleType, rule.value, rule.createdAt, null, world.nextChange())
            world.user.dao().upsertSpamRule(again)
            world.catchUp.run()

            assertEquals(MessagePlace.SPAM, world.placeOf(later))
        }

    /** The row written anew, as after a rule update. */
    private suspend fun rewrite(ref: MessageRef) {
        val row = world.rowOf(ref)
        val placed = placeRewritten(row, row.heldSeq, world.noteAt(ref), world.user.snapshot(false))
        world.derived.dao().updatePlacement(
            row.rowId,
            placed.effect.category,
            placed.effect.reason,
            placed.effect.placement,
            warningsText(placed.effect.warnings),
        )
        world.derived.dao().updateHeld(row.rowId, placed.heldSeq)
    }

    @Test
    fun aMessageInSpamThatIsBinnedRewrittenAndRestoredIsInSpamAgain() =
        runBlocking {
            ready()
            repo.markSpam(chatOf(world.arrive(sms(1))))
            val later = world.arrive(sms(2))
            assertEquals(MessagePlace.SPAM, world.placeOf(later))
            repo.moveToBin(listOf(world.handle(later)))
            rewrite(later)

            repo.takeOutOfBin(listOf(world.handle(later)))

            assertEquals(MessagePlace.SPAM, world.placeOf(later))
        }

    @Test
    fun aDeathInThePassKeepsTheLastKnownAnswerForASimThatCannotBeRead() =
        runBlocking {
            ready(home)
            (1L..MANY).forEach { world.receive(sms(it)) }
            block(checkNotNull(world.rows().first().senderKey))
            world.catchUp.run()
            assertEquals(MANY, blocked())

            diesThenSimUnread { world.catchUp.run() }
        }

    @Test
    fun aDeathInRecomputingAllKeepsTheLastKnownAnswerToo() =
        runBlocking {
            ready(home)
            (1L..MANY).forEach { world.receive(sms(it)) }
            block(checkNotNull(world.rows().first().senderKey))
            world.catchUp.run()

            diesThenSimUnread { world.catchUp.recomputeAll() }
        }

    // A foreign SIM goes in, [pass] dies inside, and the SIM then cannot be read.
    private suspend fun diesThenSimUnread(pass: suspend () -> Unit) {
        world.phone.countries = abroad
        world.driver.dieAt = world.driver.steps + 700
        assertTrue(runCatching { pass() }.exceptionOrNull() is Died)
        world.restart()
        assertTrue("some rows are still blocked", blocked() in 1 until MANY)
        world.phone.simsKnown = false

        world.catchUp.run()

        assertEquals("a block does not act on an assumed key", 0, blocked())
        assertEquals("true", world.derived.dao().state(SyncKey.ANY_ABROAD))
    }

    private suspend fun trustedWithARule(): MessageRef {
        ready()
        val first = world.arrive(sms(1))
        repo.markSpam(chatOf(first))
        repo.setOnList(keyOf(first), SenderList.TRUSTED, true)
        val later = world.arrive(sms(2))
        assertEquals(MessagePlace.INBOX, world.placeOf(later))
        return later
    }

    private suspend fun rule() =
        world.user
            .dao()
            .spamRules()
            .single()

    @Test
    fun endingTrustMakesTheSenderRuleCountAgain() =
        runBlocking {
            val later = trustedWithARule()
            val made = rule().createdAt
            world.phone.now += 10

            repo.setOnList(keyOf(later), SenderList.TRUSTED, false)

            assertEquals(MessagePlace.SPAM, world.placeOf(later))
            assertEquals(made, rule().createdAt)
        }

    @Test
    fun blockingEndsTrustSoThatAfterUnblockingTheRuleCounts() =
        runBlocking {
            val later = trustedWithARule()

            repo.setOnList(keyOf(later), SenderList.BLOCKED, true)
            repo.setOnList(keyOf(later), SenderList.BLOCKED, false)

            assertEquals(MessagePlace.SPAM, world.placeOf(later))
        }

    @Test
    fun undoOfTrustMakesTheSenderRuleCountAgain() =
        runBlocking {
            ready()
            val first = world.arrive(sms(1))
            repo.markSpam(chatOf(first))
            val trusted = repo.setOnList(keyOf(first), SenderList.TRUSTED, true)
            val later = world.arrive(sms(2))

            repo.undo(checkNotNull(trusted.undo))

            assertEquals(MessagePlace.SPAM, world.placeOf(later))
        }

    @Test
    fun anActThatEndsNoTrustLeavesTheRuleAsItWas() =
        runBlocking {
            ready()
            val first = world.arrive(sms(1))
            repo.markSpam(chatOf(first))
            val number = rule().changeSeq

            repo.setOnList(keyOf(first), SenderList.TRUSTED, false)
            repo.setOnList(keyOf(first), SenderList.BLOCKED, true)

            assertEquals(number, rule().changeSeq)
        }

    @Test
    fun aNewUserDatabaseHoldsNoMessageBack() =
        runBlocking {
            ready()
            val ref = world.arrive(sms(1))
            world.derived.dao().updateHeld(world.rowOf(ref).rowId, 40)
            world.seed("new")
            val rule = SpamRuleRow(0, SpamRuleType.SENDER, keyOf(ref), 1, null, world.nextChange())
            world.user.dao().upsertSpamRule(rule)

            world.catchUp.run()

            assertEquals(MessagePlace.SPAM, world.placeOf(ref))
            assertEquals(0L, world.rowOf(ref).heldSeq)
        }

    private suspend fun block(key: String) =
        world.user.dao().upsertSenderRule(SenderRuleRow(key, SenderList.BLOCKED, 1, null, world.nextChange()))

    private suspend fun blocked() = world.rows().count { it.placement == MessagePlace.BLOCKED }

    /** Rows showing with a foreign SIM in, whose sender is blocked once it is out. */
    private suspend fun manyBlockedButShowing() {
        ready(abroad)
        (1L..MANY).forEach { world.receive(sms(it)) }
        block(checkNotNull(world.rows().first().senderKey))
        world.catchUp.run()
        assertEquals(0, blocked())
    }

    /** Runs [pass] with the SIM out, dies inside it, then puts the SIM back before the next start. */
    private suspend fun dieInside(pass: suspend () -> Unit) {
        world.phone.countries = home
        // Inside the second page of 500.
        world.driver.dieAt = world.driver.steps + 700
        assertTrue(runCatching { pass() }.exceptionOrNull() is Died)
        world.restart()
        assertTrue("some pages were placed", blocked() in 1 until MANY)
        world.phone.countries = abroad
        world.catchUp.run()
    }

    @Test
    fun aDeathInTheForeignSimPassLeavesNoRowWrongWhenTheSimGoesBack() =
        runBlocking {
            manyBlockedButShowing()

            dieInside { world.catchUp.run() }

            assertEquals(0, blocked())
        }

    @Test
    fun aDeathInRecomputingAllLeavesNoRowWrongWhenTheSimGoesBack() =
        runBlocking {
            manyBlockedButShowing()

            dieInside { world.catchUp.recomputeAll() }

            assertEquals(0, blocked())
        }

    private suspend fun walkEveryStep(pass: suspend () -> Unit) {
        var n = 1
        do {
            world.startOver()
            world.phone.countries = abroad
            world.catchUp.run()
            val marked = world.arrive(sms(1))
            repo.markSpam(chatOf(marked))
            val later = world.arrive(sms(2))
            val other = world.arrive(sms(3, OTHER_LOCAL))
            block(keyOf(other))
            world.catchUp.run()
            world.phone.countries = home
            world.driver.dieAt = world.driver.steps + n
            val death = runCatching { pass() }.exceptionOrNull()
            val died = world.driver.died
            assertTrue("only the death asked for, at $n", death == null || death is Died)

            world.restart()
            pass()

            val places = listOf(marked, later, other).map { world.placeOf(it) }
            val expected = listOf(MessagePlace.SPAM, MessagePlace.INBOX, MessagePlace.BLOCKED)
            assertEquals("at step $n", expected, places)
            assertEquals("at step $n", "false", world.derived.dao().state(SyncKey.ANY_ABROAD))
            n++
        } while (died)
        assertTrue("the steps were walked", n > 5)
    }

    @Test
    fun aDeathAtAnyStepOfTheForeignSimPassEndsInTheSameState() = runBlocking { walkEveryStep { world.catchUp.run() } }

    @Test
    fun aDeathAtAnyStepOfRecomputingAllEndsInTheSameState() =
        runBlocking { walkEveryStep { world.catchUp.recomputeAll() } }
}
