// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Very long, broken and odd input (RULE-52 to 54). A failure names a case or a number, never a text.

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.sorting.ARRIVAL
import com.itoolverse.sabsorted.parser.sorting.LIST
import com.itoolverse.sabsorted.parser.sorting.PHONE
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.STRANGER
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorter
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

private const val HUGE = 1_000_000
private val GENEROUS = Duration.ofSeconds(10)

private val HOSTILE =
    mapOf(
        "digits" to "1",
        "one letter" to "a",
        "many words" to "a ",
        "hyphened words" to "a-",
        "six-digit numbers" to "482915 ",
        "rupee marks" to "Rs ",
        "code words" to "otp ",
        "delivery code words" to "DAC ",
        "short numbers" to "1 ",
        "points" to ". ",
        "schemes" to "http://",
        "dotted letters" to "a.a.",
        "masks" to "xx",
        "combining marks" to "\u0301",
        "zero-width" to "\u200B",
        "right-to-left marks" to "\u200F",
        "lone surrogates" to "\uD800",
        "line breaks" to "\n",
        "brackets" to "( ",
        "digit scripts" to "1\u0967\u09E7\u0BE7",
        "prefixed codes" to "G-482915 ",
    )

// For 4 times the text, linear work takes about 4 times as long and quadratic work up to 16 times. A
// quadratic step beside the linear work of a sort already shows at 7 to 8 times.
private const val GROWTH_WARM_RUNS = 10
private const val GROWTH_RUNS = 7

// A busy machine can slow every long run of one round. Real growth shows in each of them.
private const val GROWTH_ROUNDS = 3
private const val GROWTH_FACTOR = 6
private const val GROWTH_SLACK_NANOS = 1_000_000L
private const val LONG_SORT_NANOS = 250_000_000L

private const val MARKER = "Zyxmarker"
private val HASH = Regex("@[0-9a-f]+")

class HostileInputTest {
    // The real clock, so that the time limit of a sort is in force.
    private val timed = MessageSorter(LIST)

    private fun repeated(
        unit: String,
        length: Int,
    ) = unit.repeat(length / unit.length)

    private fun timedSort(
        sender: String?,
        body: String,
    ) = timed.sort(IncomingMessage(sender, body, ARRIVAL, ZONE), STRANGER)

    @Test
    fun `a million hostile characters are sorted and checked in time`() {
        for ((name, unit) in HOSTILE) {
            val body = repeated(unit, HUGE)
            for (sender in listOf(PHONE, SERVICE)) {
                assertTimeoutPreemptively(GENEROUS, {
                    assertNotEquals(Reason.SORTING_FAILED, timedSort(sender, body).reason, name)
                    assertFalse(timed.quickCheck(sender, body, ARRIVAL, ZONE).failed, name)
                }, name)
            }
        }
    }

    @Test
    fun `four times the text takes about four times as long and never long`() {
        for ((name, unit) in HOSTILE) {
            val short = repeated(unit, 1_000)
            val long = repeated(unit, 4_000)
            // Compiled code first: a slow first run of the short text would hide the growth.
            repeat(GROWTH_WARM_RUNS) {
                nanosToSort(short)
                nanosToSort(long)
            }
            val within = (1..GROWTH_ROUNDS).any { growsWithinLimit(name, short, long) }
            assertTrue(within, "$name: grows too fast")
        }
    }

    // One round of runs. The bound on the time itself holds in every round.
    private fun growsWithinLimit(
        name: String,
        short: String,
        long: String,
    ): Boolean {
        val shortRuns = LongArray(GROWTH_RUNS)
        val longRuns = LongArray(GROWTH_RUNS)
        repeat(GROWTH_RUNS) {
            shortRuns[it] = nanosToSort(short)
            longRuns[it] = nanosToSort(long)
        }
        assertTrue(longRuns.sorted()[GROWTH_RUNS / 2] <= LONG_SORT_NANOS, "$name: too long")
        // The fastest runs show the work itself: a pause of the machine only ever adds to a run.
        return longRuns.min() <= shortRuns.min() * GROWTH_FACTOR + GROWTH_SLACK_NANOS
    }

    private fun nanosToSort(body: String): Long {
        val start = System.nanoTime()
        timedSort(PHONE, body)
        return System.nanoTime() - start
    }

    @Test
    fun `no number is offered from where a very long text is cut`() {
        val bodies =
            listOf(
                "1".repeat(100_000),
                "Your OTP is " + "4".repeat(100_000),
                "a ".repeat(1_990) + "OTP is 482915 " + "b".repeat(100),
                "word ".repeat(799) + "OTP 482915 is not yours",
            )
        bodies.forEachIndexed { case, body ->
            val codes = sorter.sort(message(SERVICE, body), STRANGER).codes.codes
            assertEquals(emptyList<String>(), codes.map { it.value }, "case $case")
        }
    }

    @Test
    fun `a very long text is not cut in the middle of a number`() {
        val words = MessageText.of("a ".repeat(1_996) + "482915829 more").words
        assertTrue(words.last().text == "a", "half a number is the last word")
    }

    @Test
    fun `any sender is read without an error`() {
        val senders =
            listOf(
                null,
                "",
                "   ",
                "\u200F",
                "\uD800",
                "a".repeat(100_000),
                "1".repeat(100_000),
                "AX-" + "A".repeat(100_000),
            )
        senders.forEachIndexed { case, sender ->
            assertTimeoutPreemptively(GENEROUS) {
                val result = timedSort(sender, "Your OTP is 482915.")
                assertEquals(Reason.OTP_FOUND, result.reason, "case $case")
                assertFalse(timed.quickCheck(sender, "Hello", ARRIVAL, ZONE).failed, "case $case")
            }
        }
    }

    @Test
    fun `an empty body or one of spaces matches nothing`() {
        listOf("", " ", " \n\t ".repeat(10_000)).forEachIndexed { case, body ->
            val result = sorter.sort(message(SERVICE, body), STRANGER)
            assertEquals(Reason.NOTHING_MATCHED, result.reason, "case $case")
            assertEquals(Placement.INBOX, result.placement, "case $case")
        }
    }

    // A time that no calendar date can hold fails both checks, and the message stays in the inbox.
    @Test
    fun `the ends of time and odd time zones never throw or hide a message`() {
        val zones: List<ZoneId> =
            listOf(ZoneOffset.MIN, ZoneOffset.MAX, ZoneId.of("Pacific/Kiritimati"), ZoneId.of("Etc/GMT+12"))
        val body = "482915 is your OTP to pay Rs 500 tomorrow. Bill due on 29 Feb."
        for (time in listOf(Instant.MIN, Instant.MAX, Instant.EPOCH, Instant.ofEpochMilli(Long.MAX_VALUE))) {
            val dated = time != Instant.MIN && time != Instant.MAX
            val codes = if (dated) listOf("482915") else emptyList()
            val channel = if (dated) AlertChannel.CODES else AlertChannel.PEOPLE
            for (zone in zones) {
                val case = "$time $zone"
                val result = sorter.sort(IncomingMessage(PHONE, body, time, zone), STRANGER)
                assertEquals(Placement.INBOX, result.placement, case)
                assertEquals(codes, result.codes.codes.map { it.value }, case)
                val quick = sorter.quickCheck(PHONE, body, time, zone)
                assertEquals(!dated, quick.failed, case)
                assertEquals(codes, quick.codes.codes.map { it.value }, case)
                assertEquals(dated, quick.codes.isProtected, case)
                assertEquals(channel, quick.channel, case)
            }
        }
    }

    @Test
    fun `ten thousand rules, empty ones and very long ones move nothing they do not name`() {
        val rules =
            List(10_000) { WordSpamRule(listOf("nothing$it"), Instant.EPOCH) } +
                List(100) { SenderSpamRule(phoneSender(n = 100 + it), Instant.EPOCH) } +
                WordSpamRule(listOf(""), Instant.EPOCH) +
                WordSpamRule(emptyList(), Instant.EPOCH) +
                WordSpamRule(listOf("hello " + "x".repeat(100_000)), Instant.EPOCH) +
                SenderSpamRule("", Instant.EPOCH)
        assertTimeoutPreemptively(GENEROUS) {
            val result = sorter.sort(message(PHONE, "Hello there"), STRANGER, PersonDecisions(spamRules = rules))
            assertEquals(Placement.INBOX, result.placement)
            assertNotEquals(Reason.SORTING_FAILED, result.reason)
        }
    }

    @Test
    fun `no public type shows the text of a message or what was read from it`() {
        val body = "Rs 739158.00 debited from a/c XX7352 to $MARKER Stores. Your OTP is 482915. $MARKER"
        val facts = SenderFacts(savedContact = Known.NO, contactName = MARKER)
        val rule = WordSpamRule(listOf(MARKER), Instant.EPOCH)
        val senderRule = SenderSpamRule(MARKER, Instant.EPOCH)
        val moves = Moves(Category.MONEY, Category.OFFERS)
        val decisions = PersonDecisions(spamRules = listOf(rule, senderRule), moves = moves)
        val earlier = EarlierResult(false, true, ARRIVAL)
        val input = message(MARKER, body)
        val result = sorter.sort(input, facts, decisions, earlier = earlier)
        assertTrue(result.money.payee?.contains(MARKER) == true, "the marker was not read")
        assertEquals(listOf("482915"), result.codes.codes.map { it.value })
        assertEquals(73_915_800L, result.money.amountPaise)
        assertEquals("7352", result.money.accountDigits)
        var readings = 0L
        val late = MessageSorter(LIST) { readings++ * 3_000_000_000L }.sort(input, facts)
        assertEquals(Reason.SORTING_FAILED, late.reason)
        val shown =
            listOf(input, facts, rule, senderRule, moves, decisions, earlier, sorter, LIST, Evidence(MARKER)) +
                parts(result) +
                parts(late) +
                sorter.quickCheck(MARKER, body, ARRIVAL, ZONE) +
                sorter.tryRule(rule, MARKER, body)
        // The marker, the code, the amount in rupees and in paise, and the account digits.
        val secrets = listOf(MARKER, "482915", "739158", "739,158", "7,39,158", "73915800", "7352")
        shown.forEachIndexed { case, part ->
            // Without the hash of an object, which is digits of its own.
            val text = part.toString().replace(HASH, "")
            assertFalse(secrets.any { text.contains(it, ignoreCase = true) }, "case $case")
        }
    }

    private fun parts(result: SortResult): List<Any?> =
        listOf(result, result.evidence, result.codes, result.money, result.dates, result.dates.delivery) +
            result.codes.codes +
            result.sender +
            result.byRules

    private fun message(
        sender: String?,
        body: String,
    ) = IncomingMessage(sender, body, ARRIVAL, ZONE)

    companion object {
        @JvmStatic
        @BeforeAll
        fun warm() {
            MessageSorter(LIST).warmUp()
            sorter.sort(IncomingMessage(PHONE, "1 OTP Rs 2 a.example ".repeat(190), ARRIVAL, ZONE))
        }
    }
}
