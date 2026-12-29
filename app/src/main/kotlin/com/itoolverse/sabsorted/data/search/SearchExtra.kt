// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.search

import com.itoolverse.sabsorted.data.derived.ExtractedValueRow
import com.itoolverse.sabsorted.data.derived.ValueName
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlin.math.abs

private const val PAISE = 100L

/**
 * What goes into the `extra` column: the values read from a message that a person may type although the text
 * writes them in another way. [brandName] is the name shown for the sender.
 */
fun searchExtra(
    values: List<ExtractedValueRow>,
    brandName: String?,
): String =
    (values.mapNotNull(::typedForm) + listOfNotNull(brandName))
        .map(::searchText)
        .filter(String::isNotEmpty)
        .joinToString(" ")

private fun typedForm(value: ExtractedValueRow): String? =
    when (value.name) {
        ValueName.AMOUNT, ValueName.BALANCE, ValueName.AVAILABLE_LIMIT -> value.numberValue?.let(::rupees)
        ValueName.ACCOUNT_DIGITS, ValueName.PAYEE -> value.textValue
        ValueName.TRANSACTION_DATE, ValueName.DUE_DATE, ValueName.DELIVERY_DATE -> value.textValue?.let(::monthOf)
        else -> null
    }

private fun rupees(paise: Long): String {
    val rest = abs(paise % PAISE)
    val fraction = if (rest == 0L) "" else "." + rest.toString().padStart(2, '0')
    return "${abs(paise / PAISE)}$fraction"
}

// A date written with digits names its month too.
private fun monthOf(date: String): String? =
    try {
        val day = LocalDate.parse(date)
        "${englishMonth(day.monthValue)} ${day.year} ${hindiMonth(day.monthValue)}"
    } catch (ignored: DateTimeParseException) {
        null
    }
