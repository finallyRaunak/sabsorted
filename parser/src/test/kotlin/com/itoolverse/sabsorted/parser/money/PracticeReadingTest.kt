// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.sender.readSender
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.datesIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId

// Failures name message ids only.
class PracticeReadingTest {
    private fun wrong(right: (LabelledSms, MessageText) -> Boolean): List<String> =
        PracticeSet.all.filterNot { right(it, MessageText.of(it.sms.body)) }.map { it.id }

    private fun money(
        message: LabelledSms,
        text: MessageText,
    ) = readMoney(text, findMovement(text, kind(message)), findBill(text, kind(message), dates(message, text)))

    private fun read(
        message: LabelledSms,
        text: MessageText,
    ) = readDates(
        text,
        dates(message, text),
        findMovement(text, kind(message)),
        findBill(text, kind(message), dates(message, text)),
        isDelivery = false,
        arrival = arrival(message),
    )

    private fun kind(message: LabelledSms) = readSender(message.sms.sender).kind

    private fun arrival(message: LabelledSms) =
        Instant.ofEpochMilli(message.sms.receivedAtMillis).atZone(ZoneId.of("Asia/Kolkata")).toLocalDate()

    private fun dates(
        message: LabelledSms,
        text: MessageText,
    ) = datesIn(text, arrival(message))

    @Test
    fun `amounts match the labels`() {
        val missed =
            wrong { message, text ->
                val read = money(message, text)
                // In a balance message the main amount is the balance.
                val main = read.amountPaise ?: read.balancePaise?.takeIf { it == message.expected.amountPaise }
                main == message.expected.amountPaise
            }
        assertEquals(AMOUNT_MISSES, missed)
    }

    @Test
    fun `payees match the labels, apart from names outside the places a payee is read from`() {
        val missed =
            wrong { message, text ->
                val read = money(message, text).payee
                val labelled = message.expected.payee
                if (labelled == null) read == null else read.equals(labelled, ignoreCase = true)
            }
        assertEquals(PAYEE_MISSES, missed)
    }

    @Test
    fun `stated transaction dates match the labels`() {
        val missed =
            wrong { message, text ->
                val read = read(message, text)
                read.transactionDate.takeIf { read.transactionDateStated } == message.expected.transactionDate
            }
        assertEquals(DATE_MISSES, missed)
    }

    @Test
    fun `due dates match the labels`() {
        val missed = wrong { message, text -> read(message, text).dueDate == message.expected.dueDate }
        assertEquals(DUE_MISSES, missed)
    }

    private companion object {
        // No currency marker, and no label the amount stands directly after.
        val AMOUNT_MISSES = listOf("practice-money-030", "practice-otp-004")

        // The name follows `for` or a colon, or stands with no word of its own.
        val PAYEE_MISSES =
            listOf(
                "practice-money-009",
                "practice-money-017",
                "practice-money-027",
                "practice-money-042",
                "practice-money-051",
                "practice-money-058",
                "practice-money-066",
                // A Hindi name of three words.
                "practice-money-701",
            )

        // A card terminal line with no movement word, and a date in a sentence with neither it nor the amount.
        val DATE_MISSES = listOf("practice-money-027", "practice-money-703")
        val DUE_MISSES = emptyList<String>()
    }
}
