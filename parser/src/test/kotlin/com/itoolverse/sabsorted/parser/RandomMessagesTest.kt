// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Random messages made from the words the parser looks for, with digits, marks and broken characters.
// A failure prints the seed and the number of the message, never its text.

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import com.itoolverse.sabsorted.parser.sorting.ARRIVAL
import com.itoolverse.sabsorted.parser.sorting.STRANGER
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorter
import com.itoolverse.sabsorted.parser.text.TextFolding
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import java.io.File
import java.time.Instant
import kotlin.random.Random

private const val SEED = 20_261_229
private const val MESSAGES = 12_000
private const val LONG_EVERY = 1_000
private const val LONG_PIECES = 900
private const val SHORT_PIECES = 30
private const val LONGEST_NUMBER = 12

private val ZEROS = listOf('0', '\u0966', '\u09E6', '\u0BE6', '\u0660', '\uFF10')

private val MARKS =
    listOf(
        "₹",
        "Rs",
        "Rs.",
        "INR",
        "रु",
        "$",
        "/-",
        "%",
        ".",
        ",",
        ":",
        ";",
        "!",
        "?",
        "।",
        "-",
        "+",
        "*",
        "**",
        "(",
        ")",
        "/",
        "@",
        "#",
        "'",
        "\"",
        "<",
        "|",
        " ",
        " ",
        " ",
        "\n",
        "\r\n",
        "\u00A0",
        "\u2028",
        "\u200B",
        "\u200C",
        "\u200D",
        "\u200F",
        "\uFEFF",
        "\u093C",
        "\u0301",
        "\u0000",
        "\uD800",
        "\uDC00",
        "\uD83D\uDE00",
        "http://",
        "https://",
        "www.",
        ".example",
        ".apk",
        "a.example/x",
        "XX4821",
        "a/c",
        "am",
        "pm",
    )

private val SENDERS =
    listOf(
        null,
        "",
        " ",
        phoneSender(n = 3),
        phoneSender(n = 4),
        foreignSender(n = 5),
        "56161",
        "NILABK",
        "\uD800x",
        "AX-NILABK",
        "AX-NILABK-S",
        "AX-NILABK-T",
        "AX-NILACO-P",
        "AX-JANSEV-G",
        "AX-NILABK-G",
    )

// Whole stretches that single words would seldom put together: a payment with its payee, and an app file.
private val STRETCHES =
    listOf("debited from a/c XX4821 to ", "paid to ", "credited by ", "http://a.example/x.apk ", "Your OTP is ")

private val LITERAL = Regex("\"([^\"\\\\\$\n]{1,60})\"")
private val FORM_SIGNS = Regex("\\{[a-z]*}|~")

/** Every word written in the sources of the parser, so that a new word list is covered without a change here. */
private val WORDS: List<String> by lazy {
    File("src/main/kotlin")
        .walk()
        .filter { it.extension == "kt" }
        .sortedBy { it.path }
        .flatMap { file -> LITERAL.findAll(file.readText()).map { it.groupValues[1] } }
        .flatMap { it.replace(FORM_SIGNS, "").split(' ') }
        .filter { word -> word.any(Char::isLetter) }
        .distinct()
        .toList()
}

private class Made(
    val sender: String?,
    val body: String,
    val facts: SenderFacts,
)

private fun Random.number(): String {
    // Mostly one script, sometimes a mix of scripts in one number.
    val zero = if (nextInt(4) == 0) ZEROS.random(this) else '0'
    val mixed = nextInt(20) == 0
    return String(CharArray(nextInt(1, LONGEST_NUMBER)) { (if (mixed) ZEROS.random(this) else zero) + nextInt(10) })
}

private fun Random.piece(): String =
    when (nextInt(10)) {
        0, 1, 2, 3, 4 -> WORDS.random(this) + " "
        5, 6 -> number() + if (nextBoolean()) " " else ""
        7 -> listOf("Rs ", "OTP is ", "code: ", "a/c ", "due ", "order ").random(this) + number() + " "
        8 -> STRETCHES.random(this)
        else -> MARKS.random(this)
    }

private fun Random.message(index: Int): Made {
    val pieces = if (index % LONG_EVERY == 0) LONG_PIECES else nextInt(SHORT_PIECES)
    val known = { Known.entries.random(this) }
    // Only a stranger can be moved by a pattern, so half of the messages come from one.
    val facts =
        if (nextBoolean()) STRANGER else SenderFacts(savedContact = known(), nearContact = known(), wroteTo = known())
    return Made(SENDERS.random(this), buildString { repeat(pieces) { append(piece()) } }, facts)
}

/** What a result breaks, or null. */
private fun fault(made: Made): String? {
    val result = sorter.sort(IncomingMessage(made.sender, made.body, ARRIVAL, ZONE), made.facts)
    val quick = sorter.quickCheck(made.sender, made.body, ARRIVAL, ZONE)
    return when {
        result.reason == Reason.SORTING_FAILED || quick.failed -> {
            "an error inside"
        }

        else -> {
            senderFault(result) ?: codeFault(made, result, quick) ?: moneyFault(result)
                ?: decidedFault(made, result)
        }
    }
}

private fun senderFault(result: SortResult): String? {
    val business = result.sender.kind == SenderKind.BUSINESS_HEADER
    return when {
        result.placement == Placement.BLOCKED -> "blocked without a decision"
        business && result.placement == Placement.SPAM -> "a business sender in Spam"
        !business && (result.sender.brandId != null || result.sender.brandName != null) -> "a brand for another sender"
        else -> null
    }
}

private fun codeFault(
    made: Made,
    result: SortResult,
    quick: QuickCheck,
): String? {
    val values = result.codes.codes.map { it.value }
    val folded = TextFolding.fold(made.body)
    return when {
        quick.codes.codes.map { it.value } != values -> "other codes in the quick check"
        quick.codes.isProtected != result.codes.isProtected -> "other protection in the quick check"
        values.any { !standsIn(it, folded) } -> "a code that is not in the message"
        else -> null
    }
}

// As written, or as two halves with one space or hyphen between. A number is never a part of a longer one.
private fun standsIn(
    code: String,
    folded: String,
): Boolean {
    if (code.isEmpty()) return false
    val half = code.length / 2
    val halves = code.take(half) + "[ -]" + code.drop(half)
    val written = if (code.length % 2 == 0) "(?:${Regex.escape(code)}|$halves)" else Regex.escape(code)
    val whole = if (code.all { it in '0'..'9' }) "(?<![0-9])$written(?![0-9])" else written
    return Regex(whole).containsMatchIn(folded)
}

private fun moneyFault(result: SortResult): String? =
    when {
        result.money.amountPaise == 0L -> "an amount of 0"
        result.money.payee?.isBlank() == true -> "a blank payee"
        else -> null
    }

// With the person's rules and mark: they never reach a code, and word rules never reach a `-G` sender.
private fun decidedFault(
    made: Made,
    plain: SortResult,
): String? {
    val word = made.body.split(' ', '\n').firstOrNull { part -> part.any(Char::isLetter) }
    val wordRule = WordSpamRule(listOfNotNull(word), Instant.EPOCH)
    val government = plain.sender.type == MessageType.GOVERNMENT
    val protected = plain.codes.isProtected
    if (!government && !protected) return null
    val rules = listOfNotNull(wordRule, made.sender?.let { SenderSpamRule(it, Instant.EPOCH) }.takeIf { protected })
    val decisions = PersonDecisions(markedSpamAt = ARRIVAL.takeIf { protected }, spamRules = rules)
    val result = sorter.sort(IncomingMessage(made.sender, made.body, ARRIVAL, ZONE), made.facts, decisions)
    return when {
        result.placement != Placement.SPAM -> null
        protected -> "a code in Spam"
        else -> "a government sender in Spam by a word rule"
    }
}

class RandomMessagesTest {
    @Test
    fun `random messages keep every promise`() {
        val random = Random(SEED)
        repeat(MESSAGES) { index ->
            val made = random.message(index)
            val found =
                try {
                    fault(made)
                } catch (thrown: Exception) {
                    // Only its kind: the message of an exception may quote the text.
                    thrown.javaClass.simpleName
                }
            if (found != null) fail<Unit>("seed $SEED, message $index: $found")
        }
    }
}
