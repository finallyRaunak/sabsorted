// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a report cannot speak for, worked out from the labels of the set itself.

package com.itoolverse.sabsorted.parser.fixtures.measure

import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected

private val LABELS: List<Pair<String, (Expected) -> Boolean>> =
    listOf(
        "one-time codes" to { it.codes.isNotEmpty() },
        "amounts" to { it.amountPaise != null },
        "payees" to { it.payee != null },
        "payment dates" to { it.transactionDate != null },
        "due dates" to { it.dueDate != null },
        "how long a code lasts" to { it.validMinutes != null || it.minutesByCode.isNotEmpty() },
        "spam" to { it.mayBeSpam },
        "warnings" to { it.suspicious || it.warnings.isNotEmpty() },
        "kinds of warning" to { it.warnings.isNotEmpty() },
        "code protection" to { it.codeProtected },
    )

internal fun StringBuilder.notMeasured(measured: Measurement) {
    val expected = measured.messages.map { it.expected }
    val absent = LABELS.filter { (_, holds) -> expected.none(holds) }.map { it.first }
    appendLine("What this report does not measure")
    if (absent.isEmpty()) {
        appendLine("  Every kind of label is used somewhere in this set.")
    } else {
        appendLine("  Labelled in no message of this set: ${absent.joinToString()}")
        appendLine("  (An amount, payee or date shown for such a set is still counted as wrong.)")
    }
    val coded = expected.count { it.codes.isNotEmpty() }
    val timed = expected.count { it.validMinutes != null || it.minutesByCode.isNotEmpty() }
    val unnamed = expected.count { it.suspicious && it.warnings.isEmpty() }
    appendLine("  Code lifetime is labelled in $timed of ${plural(coded, "message")} with a code.")
    appendLine("  Messages that expect a warning of no labelled kind (only its presence is counted): $unnamed")
    appendLine("  No set has labels for: money in or out, account digits, balance, card limit, delivery date")
    appendLine("  and time, the words shown with a code, the brand's name, tags and the reason shown.")
    appendLine("  Speed: the runs use a clock that stands still, so the time limit is not measured.")
    appendLine("  Of the quick check only its codes are counted, not its protection or alert channel.")
    appendLine()
}
