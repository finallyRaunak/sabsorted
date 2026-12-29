// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.callBackNumbersIn
import com.itoolverse.sabsorted.parser.text.datesIn
import com.itoolverse.sabsorted.parser.text.linksIn
import java.time.LocalDate

// The names of RULE-37. Whatever leaves a doubt is no name.

private val DEBIT_BEFORE = setOf("to", "at", "towards")
private val CREDIT_BEFORE = setOf("from")

// Without a movement, only a payment that is spoken of names its payee.
private val PAYMENT_TALK = Phrases("payment", "txn", "transaction", "purchase", "भुगतान")

private val DEBIT_PARTICLES = setOf("ko", "को")
private val CREDIT_PARTICLES = setOf("se", "से")

// Which words of a date are asked for, not which day it is: any arrival with a leap year beside it does.
private val ANY_ARRIVAL = LocalDate.parse("2000-01-01")

/** The other side of the payment whose amount is the word at [amount], or null. */
internal fun readPayee(
    text: MessageText,
    movement: Movement?,
    amount: Int?,
): String? {
    if (amount == null) return null
    val names = NameReader(text)
    val credit = movement?.direction == MoneyDirection.CREDIT
    val found =
        if (movement == null) {
            val spoken = PAYMENT_TALK.all(text).any { text.words[it.first].sentence == text.words[amount].sentence }
            val next = amount + 1
            val leads = spoken && text.words.getOrNull(next)?.text in DEBIT_BEFORE
            listOfNotNull(if (leads) names.after(next) else null)
        } else {
            val sentences = setOf(text.words[movement.word.first].sentence, text.words[amount].sentence)
            val own = text.words.indices.filter { text.words[it].sentence in sentences }
            val before = if (credit) CREDIT_BEFORE else DEBIT_BEFORE
            val particles = if (credit) CREDIT_PARTICLES else DEBIT_PARTICLES
            own.filter { text.words[it].text in before }.mapNotNull(names::after) +
                own.filter { text.words[it].text in particles }.mapNotNull(names::before)
        }
    // Two different names leave no way to tell which was paid.
    return found.distinctBy { it.lowercase() }.singleOrNull()
}

/** Cuts a name out of the text beside one word, by the runs of characters between spaces. */
private class NameReader(
    private val text: MessageText,
) {
    private val cased = text.cased
    private val dateStarts = datesIn(text, ANY_ARRIVAL).map { text.words[it.words.first].start }.toSet()

    // Stretches that are never a name.
    private val barred: List<IntRange> =
        linksIn(text).map { text.words[it.words.first].start until text.words[it.words.last].end } +
            callBackNumbersIn(text).map { text.words[it.first].start until text.words[it.last].end } +
            text.words.filter { it.amount != null }.map { it.start until it.end }

    fun after(word: Int): String? {
        val tokens = ArrayList<IntRange>()
        var at = text.words[word].end
        // `to: Name` is a label, any other mark leaves nothing to read.
        if (cased.getOrNull(at) == ':') at++
        while (at < cased.length && cased[at] == ' ') at++
        val start = at
        var more = at < cased.length
        // A run past the longest name is refused whole, so it need not be read to its end.
        while (more && at - start <= LONGEST_NAME + 1) {
            val end = spaceAfter(at)
            val cut = cutAt(at, end)
            val token = cased.substring(at, cut)
            val opening = tokens.isEmpty() && NameWords.isPrefix(token)
            val over = !opening && isOver(token, at, end)
            if (!opening && !over) tokens.add(at until cut)
            more = !over && cut == end && cased.getOrNull(end) == ' '
            at = end + 1
        }
        return name(tokens)
    }

    private fun spaceAfter(from: Int): Int {
        var end = from
        while (end < cased.length && cased[end] != ' ' && cased[end] != '\n') end++
        return end
    }

    // Whether the name has ended before [token].
    private fun isOver(
        token: String,
        at: Int,
        end: Int,
    ): Boolean = token.isEmpty() || at in dateStarts || NameWords.ends(token, cased.substring(end))

    fun before(particle: Int): String? {
        val tokens = ArrayList<IntRange>()
        var end = text.words[particle].start - 1
        if (cased.getOrNull(end) != ' ') return null
        while (end > 0 && cased[end] == ' ' && text.words[particle].start - end <= LONGEST_NAME + 2) {
            var at = end
            while (at > 0 && cased[at - 1] != ' ' && cased[at - 1] != '\n') at--
            val token = cased.substring(at, end)
            val bounded = token.isEmpty() || cutAt(at, end) < end || at in dateStarts
            if (bounded || NameWords.startsBefore(token) || barred.any { at in it }) break
            tokens.add(0, at until end)
            end = at - 1
        }
        return name(tokens)
    }

    // Where the token from [from] to [to] stops at punctuation that ends a name.
    private fun cutAt(
        from: Int,
        to: Int,
    ): Int {
        fun stops(at: Int): Boolean {
            val point = cased[at] == '.' && at == to - 1
            return cased[at] in HARD_STOPS || (point && !NameWords.keepsPoint(cased.substring(from, to)))
        }
        return (from until to).firstOrNull(::stops) ?: to
    }

    private fun name(tokens: List<IntRange>): String? {
        if (tokens.isEmpty()) return null
        val start = tokens.first().first
        val end = tokens.last().last + 1
        val found = cased.substring(start, end)
        val overlaps = barred.any { it.first < end && it.last >= start }
        return found.takeIf { !overlaps && NameWords.isName(tokens.map { cased.substring(it.first, it.last + 1) }) }
    }

    private companion object {
        const val HARD_STOPS = ",;:!?।()[]{}\"|<>="
    }
}
