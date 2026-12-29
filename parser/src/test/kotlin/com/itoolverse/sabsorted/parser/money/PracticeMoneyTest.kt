// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.fixtures.corpus.BankAlert
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.sender.readSender
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.datesIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

class PracticeMoneyTest {
    private val debits = setOf(BankAlert.DEBIT, BankAlert.CARD_SPEND, BankAlert.ATM)

    private class Read(
        val movement: Movement?,
        val bill: Bill?,
        val amountPaise: Long?,
        val billPaise: Long?,
    )

    private fun read(message: LabelledSms): Read {
        val text = MessageText.of(message.sms.body)
        val sender = readSender(message.sms.sender).kind
        val arrival = Instant.ofEpochMilli(message.sms.receivedAtMillis).atZone(ZoneId.of("Asia/Kolkata"))
        val movement = findMovement(text, sender)
        val bill = findBill(text, sender, datesIn(text, arrival.toLocalDate()))

        fun paise(index: Int?) = index?.let { text.words[it].amount?.paise }
        return Read(movement, bill, paise(movement?.amount), paise(bill?.amount))
    }

    // UPI alerts go both ways, so either direction counts for them.
    private fun reached(message: LabelledSms): Boolean {
        val read = read(message)
        val moved = read.movement != null && read.amountPaise == message.expected.amountPaise
        return when (message.alert) {
            in debits -> moved && read.movement?.direction == MoneyDirection.DEBIT
            BankAlert.CREDIT -> moved && read.movement?.direction == MoneyDirection.CREDIT
            BankAlert.UPI -> moved
            BankAlert.BILL_DUE -> read.bill != null && read.billPaise == message.expected.amountPaise
            null -> moved || (read.bill != null && read.billPaise == message.expected.amountPaise)
            else -> true
        }
    }

    @Test
    fun `no order or refund of the practice set reads as a movement or a bill`() {
        val read =
            PracticeSet.all
                .filter { it.category == ExpectedCategory.ORDERS }
                .filter { read(it).let { read -> read.movement != null || read.bill != null } }
                .map { it.id }
        assertEquals(emptyList<String>(), read)
    }

    @Test
    fun `no alert is read as moving the wrong way`() {
        val wrong =
            PracticeSet.all
                .filter { it.alert in debits || it.alert == BankAlert.CREDIT }
                .filter {
                    val expected = if (it.alert in debits) MoneyDirection.DEBIT else MoneyDirection.CREDIT
                    read(it).movement?.let { movement -> movement.direction != expected } == true
                }.map { it.id }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun `bank alerts give their movement or bill, apart from known wordings`() {
        val missed =
            PracticeSet.all
                .filter { it.category == ExpectedCategory.MONEY && !reached(it) }
                .map { it.id }
        assertEquals(KNOWN_MISSES, missed)
    }

    @Test
    fun `nothing outside money and orders reads as money moved or due`() {
        val wrong =
            PracticeSet.all
                .filter { it.category != ExpectedCategory.MONEY && it.category != ExpectedCategory.ORDERS }
                .filter { read(it).let { read -> read.movement != null || read.bill != null } }
                .map { it.id }
        // A code with an expiry on a card: the code is decided before a bill is (RULE-15).
        assertEquals(listOf("practice-otp-002"), wrong)
    }

    private companion object {
        // Wordings outside the lists of RULE-27 and RULE-28, and amounts written without a currency marker.
        val KNOWN_MISSES =
            listOf(11, 13, 17, 18, 21, 25, 26, 27, 28, 29, 32, 33, 34, 36, 37, 42, 43, 51, 52, 53, 59)
                .map { "practice-money-" + it.toString().padStart(3, '0') }
    }
}
