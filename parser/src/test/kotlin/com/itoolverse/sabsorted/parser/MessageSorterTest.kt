// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.sorting.ARRIVAL
import com.itoolverse.sabsorted.parser.sorting.LIST
import com.itoolverse.sabsorted.parser.sorting.LISTED
import com.itoolverse.sabsorted.parser.sorting.PHONE
import com.itoolverse.sabsorted.parser.sorting.PROMO
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.STRANGER
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.message
import com.itoolverse.sabsorted.parser.sorting.sorted
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate

private const val MILLI = 1_000_000L
private const val CODE = "482915 is your OTP."

class MessageSorterTest {
    /** A clock that says the given time has passed from its [after]th reading on. */
    private fun jumping(
        after: Int,
        millis: Long = 2001,
    ): () -> Long {
        var reads = 0
        return { if (reads++ < after) 0L else millis * MILLI }
    }

    private fun breaking(after: Int): () -> Long {
        var reads = 0
        return { if (reads++ < after) 0L else error("The clock broke.") }
    }

    private fun assertFailed(result: SortResult) {
        assertEquals(Category.GENERAL, result.category)
        assertEquals(Reason.SORTING_FAILED, result.reason)
        assertEquals(Placement.INBOX, result.placement)
        assertNull(result.money.amountPaise)
        assertEquals(RULE_VERSION, result.ruleVersion)
    }

    @Test
    fun `a slow or broken run at any point gives an inbox result with the quick code`() {
        val body = "482915 is your OTP to pay Rs 500."
        val quick = sorter.quickCheck(SERVICE, body, ARRIVAL, ZONE)
        var failures = 0
        for (after in 1..20) {
            for (clock in listOf(jumping(after), breaking(after))) {
                val result = MessageSorter(LIST, clock).sort(message(SERVICE, body), quick = quick)
                assertEquals(1, result.codes.codes.size)
                assertTrue(result.codes.isProtected)
                assertEquals(listOf(Tag.CODE), result.tags.take(1))
                if (result.reason == Reason.SORTING_FAILED) {
                    assertFailed(result)
                    failures++
                }
            }
        }
        assertTrue(failures > 4)
    }

    @Test
    fun `without a quick check a failed run still has the codes`() {
        val result = MessageSorter(LIST, breaking(1)).sort(message(SERVICE, CODE))
        assertFailed(result)
        assertEquals(1, result.codes.codes.size)
    }

    @Test
    fun `2 seconds is in time and more is not`() {
        val inTime = MessageSorter(LIST, jumping(1, millis = 2000)).sort(message(SERVICE, CODE))
        assertEquals(Reason.OTP_FOUND, inTime.reason)
        assertFailed(MessageSorter(LIST, jumping(1)).sort(message(SERVICE, CODE)))
    }

    @Test
    fun `a finder that cannot work gives a result all the same`() {
        val far = IncomingMessage(SERVICE, CODE, Instant.MAX, ZONE)
        assertFailed(sorter.sort(far))
    }

    @Test
    fun `a failed run follows the person's decisions only, and hides no code`() {
        val failing = MessageSorter(LIST, breaking(1))
        val marked = PersonDecisions(markedSpamAt = ARRIVAL)
        assertEquals(Placement.SPAM, failing.sort(message(PHONE, "Hello."), STRANGER, marked).placement)
        assertEquals(Placement.INBOX, failing.sort(message(PHONE, CODE), STRANGER, marked).placement)
        val ruled = PersonDecisions(spamRules = listOf(SenderSpamRule(PHONE, ARRIVAL)))
        assertEquals(Placement.SPAM, failing.sort(message(PHONE, "Hello."), STRANGER, ruled).placement)
        val blocked = PersonDecisions(blocked = true)
        assertEquals(Placement.BLOCKED, failing.sort(message(PHONE, CODE), STRANGER, blocked).placement)
        val scam = "Your account is blocked. https://kyc-desk.example/form"
        val failed = failing.sort(message(PHONE, scam), STRANGER)
        assertEquals(Placement.INBOX, failed.placement)
        assertNull(failed.possibleScam)
        assertTrue(failed.warnings.isEmpty())
    }

    @Test
    fun `when no code could be looked for, nothing goes to spam`() {
        val far = IncomingMessage(PHONE, "Hello.", Instant.MAX, ZONE)
        val result = sorter.sort(far, STRANGER, PersonDecisions(markedSpamAt = ARRIVAL))
        assertEquals(Placement.INBOX, result.placement)
    }

    @Test
    fun `nothing shows the words of a message`() {
        val mark = "zqmarker"
        val body = "$mark: OTP 482915 to pay Rs 500 to $mark at https://$mark.example"
        val quick = sorter.quickCheck(mark, body, ARRIVAL, ZONE)
        val results =
            listOf(
                sorter.sort(message(mark, body), quick = quick),
                MessageSorter(LIST, breaking(1)).sort(message(mark, body), quick = quick),
            )
        val shown =
            results.flatMap {
                listOf(it, it.codes, it.money, it.dates, it.sender, it.evidence, it.byRules) + it.codes.codes
            } + quick + quick.codes + sorter
        shown.forEach { value ->
            val text = value.toString()
            assertFalse(mark in text || "482915" in text, value.javaClass.simpleName)
        }
    }

    @Test
    fun `money, dates, sender and warnings are filled in`() {
        val debit = sorted(LISTED, "Rs 1,240.00 debited from a/c ending 4821 at Green Leaf Cafe on 08-11-26.")
        assertEquals(124_000L, debit.money.amountPaise)
        assertEquals(MoneyDirection.DEBIT, debit.money.direction)
        assertEquals("4821", debit.money.accountDigits)
        assertEquals(LocalDate.of(2026, 11, 8), debit.dates.transactionDate)
        assertEquals(SenderKind.BUSINESS_HEADER, debit.sender.kind)
        assertEquals(MessageType.SERVICE, debit.sender.type)
        assertEquals(SenderCheck.RECOGNISED, debit.sender.check)
        assertEquals("Nila Bank", debit.sender.brandName)
        assertTrue(debit.warnings.isEmpty())
        val fake = sorted(PHONE, "Dear customer, your account is frozen: https://kyc-desk.example")
        assertEquals(Warning.entries.toSet(), fake.warnings)
        assertEquals(SenderCheck.MISMATCH, fake.sender.check)
        assertNull(sorted(PHONE, "Hello.").sender.check)
        assertNull(sorted(PHONE, "Hello.").money.amountPaise)
        assertNotNull(sorted(SERVICE, "Your Kartly parcel is out for delivery.").dates.delivery)
    }

    @Test
    fun `tags follow what was found, in the order of the rules`() {
        val refund = sorted(SERVICE, "Refund of Rs 899 for order 7690 credited to your a/c.")
        assertEquals(listOf(Tag.REFUND, Tag.CREDIT), refund.tags)
        val code = sorted(SERVICE, "482915 is your OTP. Rs 500 debited from a/c XX4821.")
        assertEquals(listOf(Tag.CODE, Tag.DEBIT), code.tags)
        assertEquals(listOf(Tag.OFFER), sorted(PROMO, "Visit our new store.").tags)
        assertEquals(listOf(Tag.GOVERNMENT), sorted("AX-JANSEV-G", "Health camp on Sunday.").tags)
        assertEquals(listOf(Tag.DUE), sorted(SERVICE, "Power bill of Rs 90 is due on 2 Jan.").tags)
        assertEquals(listOf(Tag.TRAVEL), sorted(SERVICE, "PNR 4827193650: your train is delayed.").tags)
        assertEquals(listOf(Tag.DELIVERY), sorted(SERVICE, "Your parcel is out for delivery.").tags)
    }

    @Test
    fun `trying a rule says whether it catches and what stops it`() {
        val rule = WordSpamRule(listOf("garden"), ARRIVAL)
        val outcomes =
            listOf(
                sorter.tryRule(rule, SERVICE, "Garden sale today."),
                sorter.tryRule(rule, SERVICE, "Nothing here."),
                sorter.tryRule(rule, SERVICE, "OTP 482915 for the garden club."),
                sorter.tryRule(rule, SERVICE, "Rs 500 debited from a/c XX4821 at Garden Stores."),
                sorter.tryRule(rule, "AX-JANSEV-G", "Garden show."),
            )
        assertEquals(RuleTrial.entries.toList(), outcomes)
        val bySender = SenderSpamRule(PHONE, ARRIVAL)
        assertEquals(RuleTrial.CAUGHT, sorter.tryRule(bySender, PHONE, "Rs 500 debited from a/c XX4821."))
        assertEquals(RuleTrial.NOT_MATCHED, sorter.tryRule(bySender, null, "Hello."))
        assertEquals(RuleTrial.STOPPED_BY_CODE, sorter.tryRule(bySender, PHONE, "OTP for order 4821."))
    }
}
