// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a sort result holds, as the rows of extracted values.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.ExtractedValueRow
import com.itoolverse.sabsorted.data.derived.ValueName
import com.itoolverse.sabsorted.parser.SortResult

/** With row number 0; dates without a time are `yyyy-mm-dd` text. */
internal fun valuesOf(result: SortResult): List<ExtractedValueRow> = codes(result) + money(result) + dates(result)

private fun codes(result: SortResult): List<ExtractedValueRow> {
    val found =
        result.codes.codes.flatMapIndexed { position, code ->
            listOfNotNull(
                ExtractedValueRow(
                    0,
                    ValueName.CODE,
                    position,
                    textValue = code.value,
                    expiresAt = code.expiresAt.toEpochMilli(),
                ),
                text(ValueName.CODE_LABEL, code.label, position),
                number(ValueName.CODE_EXPIRY_STATED, 1L.takeIf { code.expiryStated }, position),
            )
        }
    return found + listOfNotNull(text(ValueName.CODE_PURPOSE, result.codes.purpose))
}

private fun money(result: SortResult): List<ExtractedValueRow> {
    val money = result.money
    return listOfNotNull(
        number(ValueName.AMOUNT, money.amountPaise),
        text(ValueName.DIRECTION, money.direction?.name),
        text(ValueName.PAYEE, money.payee),
        text(ValueName.ACCOUNT_DIGITS, money.accountDigits),
        number(ValueName.BALANCE, money.balancePaise),
        number(ValueName.AVAILABLE_LIMIT, money.availableLimitPaise),
        text(ValueName.EVIDENCE_WORDS, result.evidence.words),
        text(ValueName.EVIDENCE_BILL, result.evidence.bill?.name),
    )
}

private fun dates(result: SortResult): List<ExtractedValueRow> {
    val dates = result.dates
    val delivery = dates.delivery
    return listOfNotNull(
        text(ValueName.TRANSACTION_DATE, dates.transactionDate?.toString()),
        number(ValueName.TRANSACTION_DATE_STATED, 1L.takeIf { dates.transactionDateStated }),
        text(ValueName.DUE_DATE, dates.dueDate?.toString()),
        text(ValueName.DELIVERY_DATE, delivery?.expectedDate?.toString()),
        text(ValueName.DELIVERY_TIME, delivery?.expectedTime?.toString()),
        number(ValueName.DELIVERED, 1L.takeIf { delivery?.delivered == true }),
    )
}

private fun text(
    name: ValueName,
    value: String?,
    position: Int = 0,
) = value?.let { ExtractedValueRow(0, name, position, textValue = it) }

private fun number(
    name: ValueName,
    value: Long?,
    position: Int = 0,
) = value?.let { ExtractedValueRow(0, name, position, numberValue = it) }
