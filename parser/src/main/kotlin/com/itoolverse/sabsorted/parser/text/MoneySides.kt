// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

private const val PHONE_LENGTH = 10
private val PHONE_DIGITS = PHONE_LENGTH..Int.MAX_VALUE
private const val REFERENCE_LENGTH = 4
private val REFERENCE_DIGITS = REFERENCE_LENGTH..Int.MAX_VALUE
private val PHONE_STARTS = setOf("1800", "1860")
private const val NEXT_GROUP = 3

// A point and two digits.
private const val PAST_POINT = 3
private val BETWEEN_NAME_AND_NUMBER = setOf("no", "number", "id", "is")
private val BEFORE_TIME_OR_DATE = setOf("at", "on", "dated", "को", "baje", "बजे")
private val AFTER_MINIMUM = setOf("due", "amt", "amount", "bal", "balance", "payment")
private val IDENTIFIERS =
    (
        "order booking account a/c acct card code otp pin ref txn txnid invoice ticket consumer " +
            "खाता खाते ऑर्डर कोड ओटीपी"
    ).split(" ").toSet()
private val UNITS =
    (
        "din days day minute minutes min mins hour hours hrs hr ghante ghanta months month mahine weeks week " +
            "hafte years year saal sec secs seconds items item times baje kg km gb mb kb tb points दिन दिनों " +
            "घंटे घंटा मिनट महीने महीना हफ्ते साल सेकंड बजे"
    ).split(" ").toSet()

/** Asks of the number on each side of a marker whether it can be the money. */
internal class MoneySides(
    private val text: String,
    private val spans: List<Span>,
    private val words: NumberWords,
) {
    /** Not when it is masked, a reference, part of a time or date, a phone number or perhaps a code. */
    fun canBeBefore(index: Int): Boolean =
        !isMasked(index) &&
            !isReference(index) &&
            !isTimeOrDate(index) &&
            !words.isPlain(index, PHONE_DIGITS) &&
            !words.mayBeCode(index)

    /**
     * Not when it is a count, a time, a date or a phone number, and not when it may be a code while
     * the number before the marker can be the money.
     */
    fun canBeAfter(
        index: Int,
        beforeCan: Boolean,
    ): Boolean {
        val dated =
            isDate(text, words.numberEnd(index), words.word(index + 1), words.written(index)) ||
                startsWithPoint(text, spans[index].start)
        return !dated &&
            !isCounted(index) &&
            !words.isPlain(index, PHONE_DIGITS) &&
            !isHelpline(index) &&
            !(beforeCan && words.mayBeCode(index))
    }

    // `**4821`, `XX-4821`.
    private fun isMasked(index: Int): Boolean {
        val name = words.nameBefore(index)
        return text.getOrNull(spans[index].start - 1) == '*' || (name.length > 1 && name.all { it == 'x' })
    }

    // `ending 82`, `order no 4821`: the number names something.
    private fun isReference(index: Int): Boolean {
        val ending = words.nameBefore(index, BETWEEN_NAME_AND_NUMBER) == "ending"
        val name = words.nameBefore(index, BETWEEN_NAME_AND_NUMBER + "ending")
        val named = name in IDENTIFIERS || (name == "bill" && words.word(index - 1) == "no")
        return ending || (named && words.isPlain(index, REFERENCE_DIGITS))
    }

    // The `30` of `10:30`, the `26` of `27-12-26`, and `at 10.30`.
    private fun isTimeOrDate(index: Int): Boolean {
        val start = spans[index].start
        val joined =
            text.getOrNull(start - 1).let { it == ':' || it == '-' || it == '/' } &&
                text.getOrNull(start - 2)?.isDigit() == true
        val number = words.written(index)
        val point = number.indexOf('.')
        val pointed = point in 1..2 && number.length - point == PAST_POINT
        return joined || (pointed && words.nameBefore(index) in BEFORE_TIME_OR_DATE)
    }

    // A time or a count. `min due` is the minimum due, not minutes.
    private fun isCounted(index: Int): Boolean {
        var at = words.numberEnd(index)
        while (at < text.length && text[at] == ' ') at++
        val unit = words.word(index + 1)
        val minimum = unit == "min" && words.word(index + 2) in AFTER_MINIMUM
        val alone = NumberToken.of(words.word(index))?.tail?.isEmpty() == true
        return alone && ((unit in UNITS && !minimum) || text.getOrNull(at) == '%')
    }

    // `1800 123 4567`.
    private fun isHelpline(index: Int): Boolean {
        val end = words.numberEnd(index)
        var last = end + 1
        while (text.getOrNull(last)?.isDigit() == true) last++
        return words.word(index) in PHONE_STARTS && text.getOrNull(end) == ' ' && last - end - 1 >= NEXT_GROUP
    }
}
