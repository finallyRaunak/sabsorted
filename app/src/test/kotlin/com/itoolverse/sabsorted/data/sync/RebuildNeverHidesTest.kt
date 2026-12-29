// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.RuleTrial
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val ROUNDS = 10
private const val MESSAGES = 50
private const val SENDERS = 8

private val TEXTS =
    listOf(
        "Made-up hello, see you at the park.",
        "Your made-up OTP is 123456. Do not share it.",
        "Flat 50% off on made-up shoes today only.",
        "Rs 250.00 debited from made-up account XX1234.",
        "Your made-up account will be blocked today. Update: made-up.example/kyc",
        "Your made-up parcel is out for delivery.",
    )

/** Random messages, rules and decisions; then every row is sorted again by rules that have changed. */
class RebuildNeverHidesTest {
    @get:Rule
    val world = SyncWorld()

    private fun sender(n: Int) = if (n % 4 == 0) foreignSender(n) else phoneSender(n)

    private fun key(n: Int) = checkNotNull(KeyMaker(world.phone, OwnNumbers()).senderKey(sender(n), "IN")).value

    private suspend fun rules(random: Random) {
        var seq = 0L
        repeat(SENDERS) { n ->
            if (random.nextInt(3) == 0) {
                world.user.dao().upsertSpamRule(
                    SpamRuleRow(0, SpamRuleType.SENDER, key(n), MADE_UP_TIME, null, ++seq),
                )
            }
            if (random.nextInt(5) == 0) {
                world.user.dao().upsertSenderRule(SenderRuleRow(key(n), SenderList.TRUSTED, MADE_UP_TIME, null, ++seq))
            }
        }
        repeat(random.nextInt(1, 4)) {
            val rule = SpamRuleRow(0, SpamRuleType.WORDS, "made-up-$it", MADE_UP_TIME, null, ++seq)
            world.user.dao().upsertSpamRule(rule)
        }
        val info = checkNotNull(world.user.dao().info())
        world.user.dao().putInfo(info.copy(lastChange = seq))
    }

    // Each call of either stand-in is its own throw of the dice, so both versions of the rules differ.
    private fun newRules(random: Random) {
        world.parser = { message, facts ->
            val text = TEXTS[random.nextInt(TEXTS.size)]
            val changed = IncomingMessage(message.sender, text, message.receivedAt, message.zone)
            MessageSorter().sort(changed, facts)
        }
        world.tries = { _, _, _ -> if (random.nextInt(3) == 0) RuleTrial.CAUGHT else RuleTrial.NOT_MATCHED }
    }

    private suspend fun round(seed: Int): Int {
        val random = Random(seed)
        world.reset()
        world.phone.contacts = emptyList()
        newRules(random)
        rules(random)
        repeat(MESSAGES) { n ->
            val from = random.nextInt(SENDERS)
            val text = TEXTS[random.nextInt(TEXTS.size)]
            world.store.add(
                storedSms(id = n + 1L, address = sender(from), body = text, dateMs = MADE_UP_TIME + n * 1_000L),
            )
        }
        world.import.run()
        world.stored(*world.rows().map { MessageRef(it.kind, it.providerId) }.toTypedArray()).forEach { message ->
            if (random.nextInt(6) == 0) world.addNote(message) { it.copy(archivedAt = MADE_UP_TIME) }
        }
        world.catchUp.run()
        val before = world.rows().associateBy { it.providerId }

        newRules(random)
        world.phone.contacts =
            (0 until SENDERS).filter { random.nextBoolean() }.map { Contact(sender(it), "Made-up $it") }
        world.contacts.run()
        world.derived.dao().markStale(before.values.mapNotNull { it.senderKey }.distinct())
        assertEquals("seed $seed", PassEnd.CLEAN, world.rebuild.run())

        world.rows().forEach { row ->
            val old = checkNotNull(before[row.providerId])
            val case = "seed $seed message ${row.providerId}"
            assertEquals(case, RULE_VERSION, row.ruleVersion)
            if (old.placement != MessagePlace.SPAM) assertEquals(case, old.placement, row.placement)
            if (old.codeProtected) assertTrue(case, row.codeProtected)
        }
        return before.values.count { it.placement == MessagePlace.SPAM }
    }

    @Test
    fun `a rebuild moves no message out of the inbox or archive, and none into Spam`() =
        runBlocking<Unit> {
            val inSpam = (1..ROUNDS).sumOf { round(it) }
            // The rules are at work: without them this would show nothing.
            assertTrue("in Spam: $inSpam", inSpam in 1 until ROUNDS * MESSAGES)
        }
}
