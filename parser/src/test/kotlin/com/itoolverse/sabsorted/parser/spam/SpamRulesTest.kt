// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SenderSpamRule
import com.itoolverse.sabsorted.parser.SpamRule
import com.itoolverse.sabsorted.parser.WordSpamRule
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.sorting.ruleHits
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class SpamRulesTest {
    private val open = RuleGuards(codeProtected = false, moneyMoved = false, government = false)
    private val code = RuleGuards(codeProtected = true, moneyMoved = false, government = false)
    private val money = RuleGuards(codeProtected = false, moneyMoved = true, government = false)
    private val government = RuleGuards(codeProtected = false, moneyMoved = false, government = true)

    private fun words(vararg entries: String) = WordSpamRule(entries.toList(), Instant.EPOCH)

    private fun from(sender: String) = SenderSpamRule(sender, Instant.EPOCH)

    private fun caught(
        rule: SpamRule,
        body: String,
        sender: String? = phoneSender(n = 1),
        guards: RuleGuards = open,
    ) = matchesRule(rule, sender, MessageText.of(body), guards)

    @Test
    fun `any one word or phrase of a word rule is enough`() {
        val rule = words("Lottery", "gold loan", "क़र्ज़")
        assertEquals(true, caught(rule, "A LOTTERY for you"))
        assertEquals(true, caught(rule, "Cheap gold-loan today"))
        assertEquals(true, caught(rule, "कर्ज चाहिए?"))
        assertEquals(false, caught(rule, "gold and a loan"))
        assertEquals(false, caught(rule, "Buy gold. Loan closed."))
        assertEquals(false, caught(rule, "lotteryy"))
    }

    @Test
    fun `whatever a person types cannot fail or catch everything`() {
        assertEquals(false, caught(words(), "Anything at all"))
        assertEquals(false, caught(words("", "  ", "!!", "😀"), "Anything at all 😀 !!"))
        assertEquals(false, caught(words("{x}", "a~", "%"), "Anything at all"))
        assertEquals(true, caught(words("Rs 500"), "Pay rs.500 now"))
        assertEquals(false, caught(words("Rs 500"), "Pay Rs 900 now"))
        assertEquals(true, caught(words("50% off"), "Get 50% OFF"))
    }

    @Test
    fun `a sender rule compares sender identity`() {
        val business = from(businessSender("NILABK", SenderType.PROMOTIONAL))
        assertEquals(true, caught(business, "Hello", businessSender("nilabk", SenderType.PROMOTIONAL, "BV")))
        assertEquals(false, caught(business, "Hello", businessSender("NILABK", SenderType.TRANSACTIONAL)))
        assertEquals(true, caught(from(phoneSender(n = 1)), "Hello"))
        assertEquals(false, caught(from(phoneSender(n = 2)), "Hello"))
        assertEquals(false, caught(from(""), "Hello", ""))
        assertEquals(false, caught(from(phoneSender(n = 1)), "Hello", null))
    }

    @Test
    fun `no rule catches a message with a code`() {
        assertEquals(false, caught(words("hello"), "Hello", guards = code))
        assertEquals(false, caught(from(phoneSender(n = 1)), "Hello", guards = code))
    }

    @Test
    fun `a word rule skips money movements and government senders, a sender rule does not`() {
        listOf(money, government).forEachIndexed { case, guards ->
            assertEquals(false, caught(words("hello"), "Hello", guards = guards), "case $case")
            assertEquals(true, caught(from(phoneSender(n = 1)), "Hello", guards = guards), "case $case")
        }
    }

    // Cut to what is read of a message, such an entry would be another and much shorter one.
    @Test
    fun `an entry too long to be read whole matches nothing`() {
        assertEquals(false, caught(words("hello " + "x".repeat(10_000)), "Hello there"))
        assertEquals(false, caught(words("x".repeat(10_000)), "Hello there"))
        assertEquals(true, caught(words("x".repeat(10_000), "hello"), "Hello there"))
    }

    @Test
    fun `the sender is read once, however many sender rules there are`() {
        val rules = List(10_000) { from(phoneSender(n = it)) }
        val sender = "n".repeat(200_000)
        assertTimeoutPreemptively(Duration.ofSeconds(2)) {
            assertEquals(0, ruleHits(rules, sender, MessageText.of("Hello"), open).size)
        }
    }
}
