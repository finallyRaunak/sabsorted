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

private const val GROWTH_RUNS = 7
private const val GROWTH_FACTOR = 4

// Room for a pause of the machine, which would otherwise decide the result of a short run.
private const val GROWTH_SLACK_NANOS = 25_000_000L

private const val MARKER = "Zyxmarker"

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
    fun `twice the text does not take much more than twice the time`() {
        for ((name, unit) in HOSTILE) {
            val short = repeated(unit, 2_000)
            val long = repeated(unit, 4_000)
            val shortRuns = LongArray(GROWTH_RUNS)
            val longRuns = LongArray(GROWTH_RUNS)
            repeat(GROWTH_RUNS) {
                shortRuns[it] = nanosToSort(short)
                longRuns[it] = nanosToSort(long)
            }
            val allowed = shortRuns.sorted()[GROWTH_RUNS / 2] * GROWTH_FACTOR + GROWTH_SLACK_NANOS
            assertTrue(longRuns.sorted()[GROWTH_RUNS / 2] <= allowed, name)
        }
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
                "a".repeat(3_980) + " OTP is 482915829158291",
                "word ".repeat(799) + "OTP 482915 is not yours",
            )
        bodies.forEachIndexed { case, body ->
            val codes = sorter.sort(message(SERVICE, body), STRANGER).codes.codes
            assertEquals(emptyList<String>(), codes.map { it.value }, "case $case")
        }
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

    // A time that no calendar date can hold fails the sort, and the message stays in the inbox.
    @Test
    fun `the ends of time and odd time zones never throw or hide a message`() {
        val times = listOf(Instant.MIN, Instant.MAX, Instant.EPOCH, Instant.ofEpochMilli(Long.MAX_VALUE))
        val zones: List<ZoneId> =
            listOf(ZoneOffset.MIN, ZoneOffset.MAX, ZoneId.of("Pacific/Kiritimati"), ZoneId.of("Etc/GMT+12"))
        val body = "482915 is your OTP to pay Rs 500 tomorrow. Bill due on 29 Feb."
        for (time in times) {
            for (zone in zones) {
                val result = sorter.sort(IncomingMessage(PHONE, body, time, zone), STRANGER)
                assertEquals(Placement.INBOX, result.placement, "$time $zone")
                sorter.quickCheck(PHONE, body, time, zone)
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
    fun `no public type shows the text of a message`() {
        val body = "Rs 500.00 debited from a/c XX4821 to $MARKER Stores. Your OTP is 482915. $MARKER"
        val facts = SenderFacts(savedContact = Known.NO, contactName = MARKER)
        val rule = WordSpamRule(listOf(MARKER), Instant.EPOCH)
        val senderRule = SenderSpamRule(MARKER, Instant.EPOCH)
        val moves = Moves(Category.MONEY, Category.OFFERS)
        val decisions = PersonDecisions(spamRules = listOf(rule, senderRule), moves = moves)
        val earlier = EarlierResult(false, true, ARRIVAL)
        val input = message(MARKER, body)
        val result = sorter.sort(input, facts, decisions, earlier = earlier)
        assertTrue(result.money.payee?.contains(MARKER) == true, "the marker was not read")
        var readings = 0L
        val late = MessageSorter(LIST) { readings++ * 3_000_000_000L }.sort(input, facts)
        assertEquals(Reason.SORTING_FAILED, late.reason)
        val shown =
            listOf(input, facts, rule, senderRule, moves, decisions, earlier, sorter, LIST, Evidence(MARKER)) +
                parts(result) +
                parts(late) +
                sorter.quickCheck(MARKER, body, ARRIVAL, ZONE) +
                sorter.tryRule(rule, MARKER, body)
        shown.forEachIndexed {
            case,
            part,
            ->
            assertFalse(part.toString().contains(MARKER, ignoreCase = true), "case $case")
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
