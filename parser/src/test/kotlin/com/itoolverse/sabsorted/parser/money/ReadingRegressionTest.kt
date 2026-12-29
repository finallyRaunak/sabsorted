// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.DateDetails
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.datesIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

private val ARRIVAL = LocalDate.parse("2026-12-12")

// Failures give the places of the wordings in their list, never what was read.
class ReadingRegressionTest {
    private fun wrong(
        wordings: List<Wording>,
        read: (String) -> String?,
    ) = assertEquals(emptyList<Int>(), wordings.indices.filter { read(wordings[it].body) != wordings[it].value })

    private fun dates(
        body: String,
        isDelivery: Boolean = false,
    ): DateDetails {
        val text = MessageText.of(body)
        val dates = datesIn(text, ARRIVAL)
        val movement = findMovement(text, SenderKind.BUSINESS_HEADER)
        val bill = findBill(text, SenderKind.BUSINESS_HEADER, dates)
        return readDates(text, dates, movement, bill, isDelivery, ARRIVAL)
    }

    @Test
    fun `payees that are named`() = wrong(PAYEE_NAMED) { money(it).payee }

    @Test
    fun `text that names no payee`() = wrong(PAYEE_UNKNOWN) { money(it).payee }

    @Test
    fun `transaction dates`() =
        wrong(TRANSACTION_DATES) { body ->
            dates(body).takeIf { it.transactionDateStated }?.transactionDate?.toString()
        }

    @Test
    fun `due dates`() = wrong(DUE_DATES) { dates(it).dueDate?.toString() }

    @Test
    fun `delivery dates`() = wrong(DELIVERY_DATES) { dates(it, isDelivery = true).delivery?.expectedDate?.toString() }

    @Test
    fun amounts() = wrong(AMOUNTS) { body -> money(body).amountPaise?.let { (it / 100).toString() } }

    @Test
    fun balances() = wrong(BALANCES) { body -> money(body).balancePaise?.let { (it / 100).toString() } }

    @Test
    fun `available limits`() = wrong(LIMITS) { body -> money(body).availableLimitPaise?.let { (it / 100).toString() } }
}
