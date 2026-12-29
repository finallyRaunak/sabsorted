// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private val NOUNS = words("code codes pin password otp passcode कोड पिन पासवर्ड ओटीपी")
private val PLAIN_NOUNS = words("code codes कोड")

// The words after which `code 4821` is enough alone.
private val PLAIN_LEADS =
    words(
        "your the this gate door entry exit access start stop end ride trip visitor guest locker unlock " +
            "registration activation confirmation authorisation authorization handover return boarding " +
            "aapka आपका पंजीकरण गेट एंट्री",
    )
private val USE_OR_ENTER = words("use enter")
private val SHORT_NOUNS = words("code otp pin")
private val DELIVERY_KINDS = words("pickup delivery collection डिलीवरी पिकअप कलेक्शन")
private val YOUR = words("your")
private val AAPKA = words("आपका aapka apka")
private val VERIFY_VERBS = Phrases("verify", "log in", "login", "sign in", "confirm", "continue")
private val ACT_VERBS =
    Phrases(
        "start",
        "begin",
        "complete",
        "access",
        "open",
        "unlock",
        "activate",
        "register",
        "reset",
        "authorise",
        "authorize",
        "approve",
        "proceed",
        "pay",
    )
private val VERIFY_HINDI = Phrases("सत्यापन के लिए")
private val VERIFY_HINGLISH = Phrases("verify karne ke liye", "login karne ke liye")
private val ENTER_HINDI = Phrases("दर्ज {karein}")
private val ENTER_HINGLISH = Phrases("daal~", "dal~")

private const val BEFORE_NOUN = 3
private const val SHORTEST_NUMBER = 4
private const val AFTER_NOUN = 6
private const val AFTER_YOUR = 3
private const val LONGEST_LEAD = 4

// The word at [index] when it is in the sentence of [code].
private fun MessageText.at(
    index: Int,
    code: Candidate,
): String? = words.getOrNull(index)?.takeIf { it.sentence == words[code.first].sentence }?.text

private fun MessageText.isNoun(
    index: Int,
    code: Candidate,
): Boolean {
    val word = at(index, code)
    val before = words.getOrNull(index - 1)?.text
    val postal = word == "pin" && at(index + 1, code) == "code"
    return word in NOUNS && before !in OTHER_CODE_KINDS && !postal
}

// Where the noun would stand: directly before the code, or before the `is` or `codes are` that leads to it.
private fun MessageText.nounBefore(code: Candidate): Int {
    val before = code.first - 1
    val word = at(before, code)
    val plural = word == "are" && at(before - 1, code) == "codes"
    return if (word in LINK_WORDS || plural) before - 1 else before
}

private fun MessageText.leadsPlain(
    noun: Int,
    code: Candidate,
): Boolean {
    val lead = at(noun - 1, code)
    val checkIn = lead == "in" && at(noun - 2, code) == "check"
    return lead == null || lead in PLAIN_LEADS || checkIn
}

private fun MessageText.leads(
    phrase: Phrases,
    code: Candidate,
): Boolean =
    (code.first - LONGEST_LEAD until code.first).any { phrase.at(this, it)?.last == code.first - 1 } &&
        at(code.first - 1, code) != null

// Whether the noun has already stated a number that stands before [code].
private fun MessageText.statesAnother(
    noun: Int,
    code: Candidate,
): Boolean {
    var at = noun + 1
    if (words.getOrNull(at)?.text in LINK_WORDS) at++
    val number =
        words
            .getOrNull(at)
            ?.takeIf { it.amount == null }
            ?.text
            .orEmpty()
    return at < code.first && number.length >= SHORTEST_NUMBER && number.all { it in '0'..'9' }
}

/** The forms of RULE-58, which are enough alone to make a number a code. All stay within one sentence. */
internal class DirectForms(
    private val text: MessageText,
) {
    private val offersAnywhere = hasOfferSignal(text)
    private val offering = offerSentences(text)

    private fun offers(code: Candidate): Boolean = offersAnywhere || text.words[code.first].sentence in offering

    fun holds(code: Candidate): Boolean =
        isYourCode(code) ||
            yourCodeIs(code) ||
            useTo(code) ||
            kindOfCode(code) ||
            isKindOfCode(code) ||
            plainCode(code) ||
            aapkaCodeHai(code) ||
            enterToVerify(code)

    // `N is your … code`.
    private fun isYourCode(code: Candidate): Boolean {
        val is1 = text.at(code.last + 1, code) == "is"
        val your = text.at(code.last + 2, code) in YOUR
        val first = code.last + AFTER_YOUR
        return is1 && your && (first..first + BEFORE_NOUN).any { text.isNoun(it, code) }
    }

    // `your … code … is N`.
    private fun yourCodeIs(code: Candidate): Boolean {
        if (text.at(code.first - 1, code) != "is") return false
        val end = code.first - 2
        return (end downTo end - AFTER_NOUN).any { noun ->
            text.isNoun(noun, code) && !text.statesAnother(noun, code) &&
                (noun - 1 downTo noun - 1 - BEFORE_NOUN).any { text.at(it, code) in YOUR }
        }
    }

    // `use N to verify`, and `use code N to` anything.
    private fun useTo(code: Candidate): Boolean {
        if (text.at(code.last + 1, code) != "to") return false
        val before = text.at(code.first - 1, code)
        val named = before in SHORT_NOUNS && text.at(code.first - 2, code) in USE_OR_ENTER
        return when {
            before in USE_OR_ENTER -> {
                VERIFY_VERBS.at(text, code.last + 2) != null ||
                    (!offers(code) && ACT_VERBS.at(text, code.last + 2) != null)
            }

            named -> {
                !offers(code) && text.isNoun(code.first - 1, code) && text.at(code.last + 2, code) != null
            }

            else -> {
                false
            }
        }
    }

    // `N is pickup code`, `N is your delivery OTP`.
    private fun isKindOfCode(code: Candidate): Boolean {
        if (text.at(code.last + 1, code) != "is") return false
        var kind = code.last + 2
        if (text.at(kind, code) in YOUR) kind++
        return text.at(kind, code) in DELIVERY_KINDS && text.isNoun(kind + 1, code)
    }

    // `pickup code N`, also with `pin`, `password` or `otp`.
    private fun kindOfCode(code: Candidate): Boolean {
        val noun = text.nounBefore(code)
        val kind = text.at(noun - 1, code)
        val pickUp = kind == "up" && text.at(noun - 2, code) == "pick"
        return text.isNoun(noun, code) && (kind in DELIVERY_KINDS || pickUp)
    }

    // `code N`, `code: N` and `code is N`, at the start of a sentence or after a few words.
    private fun plainCode(code: Candidate): Boolean {
        val noun = text.nounBefore(code)
        val named = text.at(noun, code) in PLAIN_NOUNS && text.isNoun(noun, code)
        return named && code.shape != Shape.LETTERS && text.leadsPlain(noun, code) && !offers(code)
    }

    // `आपका … कोड N है` and `N आपका … कोड है`, also in Latin letters.
    private fun aapkaCodeHai(code: Candidate): Boolean {
        val valueLast =
            text.at(code.last + 1, code) in HAI &&
                text.isNoun(code.first - 1, code) &&
                (code.first - 2 downTo code.first - 2 - BEFORE_NOUN).any { text.at(it, code) in AAPKA }
        val valueFirst =
            text.at(code.last + 1, code) in AAPKA &&
                (code.last + 2..code.last + 2 + BEFORE_NOUN).any {
                    text.isNoun(
                        it,
                        code,
                    ) && text.at(it + 1, code) in HAI
                }
        return valueLast || valueFirst
    }

    // `सत्यापन के लिए N दर्ज करें` and `verify karne ke liye N daalein`.
    private fun enterToVerify(code: Candidate): Boolean =
        (text.leads(VERIFY_HINDI, code) && ENTER_HINDI.at(text, code.last + 1) != null) ||
            (text.leads(VERIFY_HINGLISH, code) && ENTER_HINGLISH.at(text, code.last + 1) != null)

    private companion object {
        val HAI = words("hai है")
    }
}
