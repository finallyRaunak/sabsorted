// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.MoneyDirection
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding
import com.itoolverse.sabsorted.parser.text.callBackNumbersIn
import com.itoolverse.sabsorted.parser.text.datesIn
import com.itoolverse.sabsorted.parser.text.linksIn
import java.time.LocalDate

// The names of RULE-37. Whatever leaves a doubt is no name.

private val DEBIT_BEFORE = setOf("to", "at", "towards")
private val CREDIT_BEFORE = setOf("from")

private val WITHDRAWN = listOf("withdraw", "wdl", "nikal", "nikl", TextFolding.fold("निकाल"), TextFolding.fold("निकल"))
private val MACHINES = setOf("atm", TextFolding.fold("एटीएम"))

// Without a movement, only a payment that is spoken of names its payee.
private val PAYMENT_TALK = Phrases("payment", "txn", "transaction", "purchase", "भुगतान")

// What may begin a line that names the other side.
private val DEBIT_LINES = setOf("to", "at")

// With a card spend, the name also stands before `par`.
private val PAR = setOf("par", "पर")
private val CARD_SPEND = Phrases("card", "कार्ड")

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
    // Cash from a machine is paid to nobody: what follows `at` is where the machine stands.
    if (amount == null || (movement != null && isCashFromMachine(text, movement))) return null
    val names = NameReader(text, movement)
    val found =
        if (movement == null) {
            askedFor(text, names, amount)
        } else {
            moved(text, names, movement, amount)
        }
    // Two different names leave no way to tell which was paid.
    return found.distinctBy { it.lowercase() }.singleOrNull()?.let { names.written[it] ?: it }
}

private fun isCashFromMachine(
    text: MessageText,
    movement: Movement,
): Boolean {
    val word = text.words[movement.word.first]
    val drawn = WITHDRAWN.any(word.text::startsWith)
    return drawn && text.words.any { it.sentence == word.sentence && it.text in MACHINES }
}

// Without a movement, only the word directly after the amount of a payment that is spoken of.
private fun askedFor(
    text: MessageText,
    names: NameReader,
    amount: Int,
): List<String> {
    val spoken = PAYMENT_TALK.all(text).any { text.words[it.first].sentence == text.words[amount].sentence }
    val next = amount + 1
    val leads = spoken && text.words.getOrNull(next)?.text in DEBIT_BEFORE
    return listOfNotNull(if (leads) names.after(next) else null)
}

// The names beside the movement: in its sentence or the amount's, or at the start of a line.
private fun moved(
    text: MessageText,
    names: NameReader,
    movement: Movement,
    amount: Int,
): List<String> {
    val credit = movement.direction == MoneyDirection.CREDIT
    val sentences = setOf(text.words[movement.word.first].sentence, text.words[amount].sentence)
    val own = text.words.indices.filter { text.words[it].sentence in sentences }
    val before = if (credit) CREDIT_BEFORE else DEBIT_BEFORE
    val lines = if (credit) CREDIT_BEFORE else DEBIT_LINES
    val particles = if (credit) CREDIT_PARTICLES else DEBIT_PARTICLES
    val leading = text.words.indices.filter { text.words[it].text in lines && text.startsLine(it) }
    val followed = (own.filter { text.words[it].text in before } + leading).distinct()
    val card = !credit && CARD_SPEND.isIn(text)
    // A line that begins with the word may as well be an instruction: `To Unblock, call us`.
    return followed.mapNotNull { names.after(it, opensLine = text.startsLine(it)) } +
        own.filter { text.words[it].text in particles }.mapNotNull(names::before) +
        own.filter { card && text.words[it].text in PAR }.mapNotNull(names::beforePar)
}

/** Cuts a name out of the text beside one word, by the runs of characters between spaces. */
private class NameReader(
    private val text: MessageText,
    movement: Movement?,
) {
    private val cased = text.cased
    private val dateStarts = datesIn(text, ANY_ARRIVAL).map { text.words[it.words.first].start }.toSet()

    // Stretches that are never a name.
    private val barred: List<IntRange> =
        linksIn(text).map { text.words[it.words.first].start until text.words[it.words.last].end } +
            callBackNumbersIn(text).map { text.words[it.first].start until text.words[it.last].end } +
            text.words.filter { it.amount != null }.map { it.start until it.end }

    // Walking back from a particle never goes past the word for the movement.
    private val moveWord: List<IntRange> =
        listOfNotNull(movement?.word?.let { text.words[it.first].start until text.words[it.last].end })

    /** A name is judged as folded and given back as the message wrote it: this holds each one so. */
    val written = HashMap<String, String>()

    fun after(
        word: Int,
        opensLine: Boolean = false,
    ): String? {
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
            more = read(tokens, at, end)
            at = end + 1
        }
        val name = name(tokens) ?: return null
        val rest = cased.substring(tokens.first().first + name.length).substringBefore('\n')
        return name.takeIf { !opensLine || !NameEnds.asksForAction(rest, text.words[word].text == "at") }
    }

    // Adds the run from [at] to [end] to the name, and says whether the name may go on.
    private fun read(
        tokens: MutableList<IntRange>,
        at: Int,
        end: Int,
    ): Boolean {
        val cut = cutAt(at, end)
        val token = cased.substring(at, cut)
        if (tokens.isEmpty() && NameEnds.isPrefix(token)) return cut == end && cased.getOrNull(end) == ' '
        val over = isOver(token, at)
        if (!over) tokens.add(at until cut)
        // `14:05` is a clock, and what led to it is no name either.
        if (isClock(cut)) tokens.clear()
        return !over && !NameEnds.closes(token) && cut == end && cased.getOrNull(end) == ' '
    }

    private fun isClock(at: Int): Boolean =
        cased.getOrNull(at) == ':' && cased.getOrNull(at - 1)?.isDigit() == true &&
            cased.getOrNull(at + 1)?.isDigit() == true

    private fun spaceAfter(from: Int): Int {
        var end = from
        while (end < cased.length && cased[end] != ' ' && cased[end] != '\n') end++
        return end
    }

    // Whether the name has ended before [token].
    private fun isOver(
        token: String,
        at: Int,
    ): Boolean = token.isEmpty() || at in dateStarts || NameEnds.ends(token, cased.substring(at + token.length))

    fun beforePar(particle: Int): String? {
        val previous = text.words.getOrNull(particle - 1)?.cased ?: return null
        val name = if (NameEnds.isBeforePar(previous)) before(particle) else null
        return name?.takeIf { NameWords.isShop(it) && followsSpending(particle, it) }
    }

    // Whether an amount or a word for spending stands directly before [name], which ends at [particle].
    private fun followsSpending(
        particle: Int,
        name: String,
    ): Boolean {
        val start = text.words[particle].start - 1 - name.length
        val word = text.words.lastOrNull { it.end <= start } ?: return false
        val direct = cased.substring(word.end, start).isBlank()
        return direct && (word.amount != null || NameEnds.isSpending(word.cased))
    }

    fun before(particle: Int): String? {
        val tokens = ArrayList<IntRange>()
        var end = text.words[particle].start - 1
        if (cased.getOrNull(end) != ' ') return null
        while (end > 0 && cased[end] == ' ' && text.words[particle].start - end <= LONGEST_NAME + 2) {
            var at = end
            while (at > 0 && cased[at - 1] != ' ' && cased[at - 1] != '\n') at--
            val token = cased.substring(at, end)
            val bounded = token.isEmpty() || cutAt(at, end) < end || at in dateStarts
            if (bounded || NameEnds.startsBefore(token) || (barred + moveWord).any { at in it }) break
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
            return cased[at] in HARD_STOPS || (point && !NameEnds.keepsPoint(cased.substring(from, to)))
        }
        return (from until to).firstOrNull(::stops) ?: to
    }

    private fun name(tokens: List<IntRange>): String? {
        if (tokens.isEmpty()) return null
        val start = tokens.first().first
        val last = tokens.last().last + 1
        // `Pvt. Ltd.` ends a sentence with the point that is its own.
        val shortened = NameEnds.isShortened(cased.substring(tokens.last().first, last))
        val end = if (shortened && cased[last - 1] == '.') last - 1 else last
        val found = cased.substring(start, end)
        val overlaps = barred.any { it.first < end && it.last >= start }
        written[found] = text.written(start, end)
        return found.takeIf { !overlaps && NameWords.isName(tokens.map { cased.substring(it.first, it.last + 1) }) }
    }

    private companion object {
        const val HARD_STOPS = ",;:!?।()[]{}\"|<>="
    }
}
