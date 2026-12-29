// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What the sorter as a whole must do, checked through its public calls.

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.sorting.ARRIVAL
import com.itoolverse.sabsorted.parser.sorting.PHONE
import com.itoolverse.sabsorted.parser.sorting.PROMO
import com.itoolverse.sabsorted.parser.sorting.STRANGER
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.message
import com.itoolverse.sabsorted.parser.sorting.sorted
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

private const val CODE = "482915 is your OTP."
private const val HOSTILE_LENGTH = 4_000
private const val HOSTILE_LIMIT_NANOS = 200_000_000L
private const val RUNS = 3

class AcceptanceTest {
    private val bundled = MessageSorter(BrandDirectory.bundled) { 0L }

    private fun sortedByBundledList(
        sender: String,
        body: String,
    ) = bundled.sort(message(sender, body), STRANGER)

    @Test
    fun `a code word with no readable code keeps a muted sender's message in the inbox and on the codes channel`() {
        val body = "OTP for order 4821"
        val ruled = PersonDecisions(spamRules = listOf(SenderSpamRule(PHONE, ARRIVAL)))
        val result = sorted(PHONE, body, decisions = ruled)
        assertEquals(Placement.INBOX, result.placement)
        assertTrue(result.codes.isProtected)
        assertTrue(result.codes.codes.isEmpty())
        assertFalse(Tag.CODE in result.tags)
        assertNotEquals(Category.OTP, result.category)
        val quick = sorter.quickCheck(PHONE, body, ARRIVAL, ZONE, coveredBySenderRule = true)
        assertEquals(AlertChannel.CODES, quick.channel)
        assertEquals(Placement.SPAM, sorted(PHONE, "Never share your OTP", decisions = ruled).placement)
    }

    @Test
    fun `a bill keeps its due tag and date, also once the date has passed`() {
        val cases = listOf("2 Jan" to LocalDate.of(2027, 1, 2), "2 Nov" to LocalDate.of(2026, 11, 2))
        for ((written, date) in cases) {
            val result = sorted("AX-NILACO-S", "Suvidha Power bill of Rs 2,180 is due on $written.")
            assertEquals(listOf(Tag.DUE), result.tags, written)
            assertEquals(date, result.dates.dueDate, written)
        }
    }

    @Test
    fun `the same words name a bank from its sender code and not from a phone number`() {
        val body = "HDFC Bank: your statement is ready."
        assertEquals("HDFC Bank", sortedByBundledList("AX-HDFCBK-S", body).sender.brandName)
        val fromNumber = sortedByBundledList(PHONE, body).sender
        assertNull(fromNumber.brandId)
        assertNull(fromNumber.brandName)
    }

    @Test
    fun `a sender of unknown format is neither warned of nor moved`() {
        for (sender in listOf("DEMOINFO", "650001", "")) {
            val result = sorted(sender, "Your documents are under review.")
            assertEquals(SenderCheck.UNKNOWN_FORMAT, result.sender.check)
            assertTrue(result.warnings.isEmpty())
            assertEquals(Placement.INBOX, result.placement)
        }
        val foreign = sorted(foreignSender(n = 1), "See you on Sunday.")
        assertTrue(foreign.warnings.isEmpty())
        assertEquals(Placement.INBOX, foreign.placement)
    }

    @Test
    fun `a government code that looks like a bank's gets no brand and the government tag`() {
        for (sender in listOf("AX-HDFCBX-G", "AX-HDFC8K-G", "AX-hdfcbk-G")) {
            val result = sortedByBundledList(sender, "Health camp in your ward on Sunday.")
            assertNull(result.sender.brandId, sender)
            assertNull(result.sender.brandName, sender)
            assertEquals(listOf(Tag.GOVERNMENT), result.tags, sender)
            assertEquals(Category.GENERAL, result.category, sender)
        }
    }

    @Test
    fun `no government message of the practice set is put in spam`() {
        val government = PracticeSet.all.filter { it.sms.sender.endsWith("-G", ignoreCase = true) }
        assertTrue(government.isNotEmpty())
        val moved = government.filter { sorted(it.sms.sender, it.sms.body).placement != Placement.INBOX }
        assertEquals(emptyList<String>(), moved.map { it.id })
    }

    @Test
    fun `no phone number of the practice set is given a brand`() {
        val numbers = PracticeSet.all.filter { senderKindOf(it.sms.sender) == SenderKind.PHONE_NUMBER }
        assertTrue(numbers.isNotEmpty())
        val branded =
            numbers.filter {
                val sender = sortedByBundledList(it.sms.sender, it.sms.body).sender
                sender.brandId != null || sender.brandName != null
            }
        assertEquals(emptyList<String>(), branded.map { it.id })
    }

    private fun senderKindOf(sender: String) = sorted(sender, "Hello.").sender.kind

    @Test
    fun `a bus ticket from a phone number is an order`() {
        val result = sorted(PHONE, "Demo Travels bus ticket: seat 14, boarding at 9:30 pm on 12 Nov.")
        assertEquals(Category.ORDERS, result.category)
    }

    @Test
    fun `a recognised sender ending does not hide the warning on an odd link`() {
        val links =
            listOf(
                "http://192.0.2.7/pay",
                "http://nila-bank.example@other.example/a",
                "https://files.example/bank.apk",
            )
        for (ending in listOf("-P", "-S", "-T", "-G", "")) {
            for ((case, link) in links.withIndex()) {
                val result = sorted("AX-NILACO$ending", "Details: $link")
                assertEquals(SenderCheck.RECOGNISED, result.sender.check, "$ending case $case")
                assertEquals(setOf(Warning.SUSPICIOUS_LINK), result.warnings, "$ending case $case")
            }
        }
    }

    @Test
    fun `a shortened link from a phone number is warned of`() {
        val shortener =
            javaClass
                .getResourceAsStream("/com/itoolverse/sabsorted/parser/link-shorteners.txt")!!
                .bufferedReader()
                .readLines()
                .first { it.isNotBlank() && !it.startsWith("#") }
        val result = sorted(PHONE, "Details: https://$shortener/demo")
        assertEquals(setOf(Warning.SUSPICIOUS_LINK), result.warnings)
    }

    @Test
    fun `a code under a transactional ending is a code like any other`() {
        val result = sorted("AX-NILACO-T", CODE)
        assertEquals(Category.OTP, result.category)
        assertEquals(MessageType.TRANSACTIONAL, result.sender.type)
    }

    @Test
    fun `a code from a foreign number is a code`() {
        val result = sorted(foreignSender(n = 2), CODE)
        assertEquals(Category.OTP, result.category)
        assertEquals(listOf("482915"), result.codes.codes.map { it.value })
        assertEquals(Placement.INBOX, result.placement)
    }

    @Test
    fun `a promotion that names a price goes to the offers channel`() {
        val quick = sorter.quickCheck(PROMO, "Recharge with Rs 299 and get 2 GB free!", ARRIVAL, ZONE)
        assertEquals(AlertChannel.OFFERS, quick.channel)
    }

    @Test
    fun `a delivered message does not change what an earlier message said`() {
        val coming = "Order 48291 will be delivered tomorrow."
        val before = sorted("AX-NILACO-S", coming).dates.delivery
        sorted("AX-NILACO-S", "Order 48291 has been delivered.")
        val after = sorted("AX-NILACO-S", coming).dates.delivery
        for (delivery in listOf(before, after)) {
            assertEquals(false, delivery?.delivered)
            assertEquals(LocalDate.of(2026, 11, 11), delivery?.expectedDate)
        }
    }

    @Test
    fun `an empty or broken message from an odd sender is sorted and stays in the inbox`() {
        val senders = listOf(null, "", "   ", "\u200B", "\uD800", "??", phoneSender(n = 3))
        val bodies = listOf("", "   ", "\uD800", "\uDC00\uFFFD", "\u0000\u200B\u202E")
        for ((s, sender) in senders.withIndex()) {
            for ((b, body) in bodies.withIndex()) {
                val result = sorted(sender, body)
                assertEquals(Placement.INBOX, result.placement, "sender $s body $b")
                assertNotEquals(Reason.SORTING_FAILED, result.reason, "sender $s body $b")
                assertNull(result.sender.brandId, "sender $s body $b")
            }
        }
    }

    @Test
    fun `a code near the cut of a long message is read the same whatever the sender's standing`() {
        val filler = "word "
        val code = "Your OTP is 482915. "
        val bodies =
            listOf(
                filler.repeat(700) + code + filler.repeat(200) to listOf("482915"),
                filler.repeat(798) + "OTP is 482915 " to emptyList(),
                filler.repeat(810) + code to emptyList(),
            )
        val decisions =
            listOf(
                PersonDecisions(),
                PersonDecisions(spamRules = listOf(SenderSpamRule(PROMO, ARRIVAL))),
                PersonDecisions(blocked = true),
            )
        for ((case, pair) in bodies.withIndex()) {
            val (body, expected) = pair
            val quick = sorter.quickCheck(PROMO, body, ARRIVAL, ZONE, coveredBySenderRule = true)
            assertEquals(expected, quick.codes.codes.map { it.value }, "case $case")
            for ((d, decided) in decisions.withIndex()) {
                val full = sorted(PROMO, body, decisions = decided)
                assertEquals(expected, full.codes.codes.map { it.value }, "case $case decision $d")
                assertEquals(quick.codes.isProtected, full.codes.isProtected, "case $case decision $d")
            }
        }
    }

    @Test
    fun `hostile messages of 4000 characters are sorted in under 200 ms each`() {
        val pieces =
            listOf(
                "1",
                "a",
                " ",
                ".",
                "a.",
                "1,",
                "1-",
                "1 ",
                "rs ",
                "Rs 1 debited ",
                "OTP 4821 ",
                "do not share code : ",
                "your account blocked ",
                "a.example/",
                "http://",
                "@",
                "+91 ",
                "12/12/26 ",
                "\n",
                "आपका खाता ",
                "\uD800",
                "\u200B",
                "bill due ",
                "order delivered ",
                "win offer ",
            )
        val timed = MessageSorter(BrandDirectory.bundled)
        timed.warmUp()
        val slow =
            pieces.indices.filter { at ->
                val body = pieces[at].repeat(HOSTILE_LENGTH).take(HOSTILE_LENGTH)
                val arrived = IncomingMessage(PHONE, body, Instant.EPOCH, ZONE)
                // The best of a few runs, so that a pause of the test machine does not count.
                val best =
                    (1..RUNS).minOf {
                        val start = System.nanoTime()
                        timed.sort(arrived, STRANGER)
                        System.nanoTime() - start
                    }
                best >= HOSTILE_LIMIT_NANOS
            }
        assertEquals(emptyList<Int>(), slow, "slow cases")
    }
}
