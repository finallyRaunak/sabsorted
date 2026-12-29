// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.text.Amount
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class ContractTest {
    @Test
    fun `no toString holds anything read from a message`() {
        val mark = "zqmarker"
        val now = Instant.EPOCH
        val day = LocalDate.of(2026, 1, 1)
        val zone = ZoneId.of("Asia/Kolkata")
        val senderRule = SenderSpamRule(mark, now)
        val wordRule = WordSpamRule(listOf(mark), now)
        val moves = Moves(Category.MONEY, Category.OTP)
        val code = FoundCode(mark, mark, now, true)
        val codes = CodeResult(listOf(code), true, mark)
        val money = MoneyDetails(1L, MoneyDirection.DEBIT, mark, mark, 2L, 3L)
        val delivery = DeliveryDetails(day, LocalTime.NOON, true)
        val dates = DateDetails(day, true, day, delivery)
        val sender = SenderDetails(SenderKind.UNKNOWN, MessageType.NONE, SenderCheck.MISMATCH, mark, mark)
        val evidence = Evidence(mark, SpamFinding.PRIZE, BillKind.BILL)
        val outcome = RuleOutcome(Category.GENERAL, Reason.NOTHING_MATCHED, null)
        val result =
            SortResult(
                Category.GENERAL,
                Reason.NOTHING_MATCHED,
                evidence,
                Placement.INBOX,
                listOf(Tag.CODE),
                setOf(Warning.SUSPICIOUS_LINK),
                codes,
                money,
                dates,
                sender,
                outcome,
                1,
            )
        val text = MessageText.of("$mark Rs 5")
        val values =
            listOf(
                IncomingMessage(mark, mark, now, zone),
                SenderFacts(Known.YES, mark),
                senderRule,
                wordRule,
                PersonDecisions(spamRules = listOf(senderRule, wordRule), moves = moves),
                moves,
                EarlierResult(null, true, now),
                code,
                codes,
                money,
                delivery,
                dates,
                sender,
                evidence,
                outcome,
                result,
                Amount(1),
                text,
                text.words.first(),
                text.words,
            )
        for ((index, value) in values.withIndex()) {
            assertFalse(value.toString().contains(mark), "value $index shows its content")
        }
    }

    @Test
    fun `sender facts fall back to the saved contact answer`() {
        assertEquals(Known.NO, SenderFacts(savedContact = Known.NO).nearContact)
    }

    @Test
    fun `the reasons are the codes of the rules in their order`() {
        val names =
            "USER_BLOCKED_SENDER USER_MARKED_SPAM USER_NOT_SPAM USER_TRUSTED_SENDER USER_SPAM_RULE " +
                "SPAM_SCAM_PATTERN SPAM_BULK_NUMBER USER_MOVED_MESSAGE USER_MOVED_SENDER SORTING_FAILED " +
                "SAVED_CONTACT OTP_FOUND REFUND_UPDATE MONEY_MOVED BILL_DUE TRAVEL_UPDATE DELIVERY_UPDATE " +
                "ORDER_UPDATE ENDING_GOVERNMENT ENDING_PROMOTIONAL OFFER_WORDS SENDER_IN_LIST PERSON_NUMBER " +
                "NOTHING_MATCHED"
        assertEquals(names.split(" "), Reason.entries.map { it.name })
        assertEquals(24, Reason.entries.size)
    }
}
