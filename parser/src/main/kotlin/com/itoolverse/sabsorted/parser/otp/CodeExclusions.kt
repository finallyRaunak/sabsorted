// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding
import com.itoolverse.sabsorted.parser.text.callBackNumbersIn
import com.itoolverse.sabsorted.parser.text.datesIn
import com.itoolverse.sabsorted.parser.text.linksIn
import com.itoolverse.sabsorted.parser.text.timesIn
import java.time.LocalDate

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private val MOVEMENTS = words("debited credited")
private val BY_WITH = words("by with")

// The longer spellings count only where the number was joined to them as money.
private val AMOUNT_MARKERS = words("rs inr rupees rupaye रु रुपये रुपए")
private val TIME_UNITS = words("seconds sec secs minutes mins min hours hrs days सेकंड मिनट घंटे दिन")
private val SEND_WORDS = words("block call dial sms to helpline कॉल")
private val MONTHS =
    words(
        "january february march april may june july august september sept october november december " +
            "jan feb mar apr jun jul aug sep oct nov dec " +
            "जनवरी फरवरी मार्च अप्रैल मई जून जुलाई अगस्त सितंबर अक्टूबर नवंबर दिसंबर",
    )

// `may` and `mar` are everyday words, so they make a year only when they stand before it.
private val EVERYDAY_MONTHS = words("may mar")
private val YEAR_WORDS = words("year")

/**
 * What RULE-19 says can never be a code. A strong code word lets `account: 4821` be one, and a
 * word of use lets `PIN: 482915` be one.
 */
internal class CodeExclusions(
    private val text: MessageText,
    arrival: LocalDate,
    private val codeWords: CodeWords,
) {
    private val labelled = LabelledNumbers(text, codeWords.hasStrong)
    private val onlyDac = codeWords.onlyDac
    private val hasUseWord = codeWords.hasUseWord
    private val dated = BooleanArray(text.words.size)
    private val addressed = BooleanArray(text.words.size)

    init {
        for (date in datesIn(text, arrival).filter { it.relative == null }) mark(dated, date.words)
        for (time in timesIn(text)) mark(dated, time.words)
        for (number in callBackNumbersIn(text)) mark(addressed, number)
        for (link in linksIn(text)) {
            // A name without scheme, `www.` or path may be a code with the next sentence written against it.
            val first = text.words[link.words.first].cased
            val glued = link.isBare && link.host.startsWith(TextFolding.lower(first) + ".")
            mark(addressed, if (glued) link.words.first + 1..link.words.last else link.words)
        }
    }

    /** Where the reference word stands when the code is directly after a bare one, or null. */
    fun bareReference(code: Candidate): Int? = labelled.bareReference(code)

    private fun mark(
        flags: BooleanArray,
        range: IntRange,
    ) {
        for (at in range) flags[at] = true
    }

    fun excludes(code: Candidate): Boolean =
        isAmount(code) ||
            isDateOrTime(code) ||
            isYear(code) ||
            isDuration(code) ||
            followsSendWord(code) ||
            (!hasUseWord && isPostalPin(text, code)) ||
            closesAddress(text, code, codeWords) ||
            countsSomething(text, code) ||
            countsJoined(text, code, codeWords) ||
            (onlyDac && isAtEvent(text, code)) ||
            labelled.excludes(code) ||
            isInAddress(code)

    private fun after(index: Int): String? =
        text.words
            .getOrNull(index + 1)
            ?.takeIf { it.sentence == text.words[index].sentence }
            ?.text

    private fun isAmount(code: Candidate): Boolean {
        val first = code.first
        val moved = text.wordBefore(first) in BY_WITH && text.wordBefore(first - 1) in MOVEMENTS
        val symbol =
            first > 0 && '₹' in text.between(first - 1, first) && text.words[first - 1].amount == null
        return moved || symbol || text.wordBefore(first) in AMOUNT_MARKERS || after(code.last) in AMOUNT_MARKERS
    }

    private fun isDateOrTime(code: Candidate): Boolean = dated[code.first] || dated[code.last]

    private fun isYear(code: Candidate): Boolean {
        if (!isYearLike(code.value)) return false
        val previous = text.wordBefore(code.first)
        val next = after(code.last)
        return previous in MONTHS || previous in YEAR_WORDS || (next in MONTHS && next !in EVERYDAY_MONTHS)
    }

    private fun isDuration(code: Candidate): Boolean = after(code.last) in TIME_UNITS

    // `SMS BLOCK 4821`, `call 1930`, and helplines written the same way.
    private fun followsSendWord(code: Candidate): Boolean {
        val word = text.wordBefore(code.first)
        return word in SEND_WORDS || (word == "free" && text.wordBefore(code.first - 1) == "toll")
    }

    private fun isInAddress(code: Candidate): Boolean = addressed[code.first] || addressed[code.last]
}
