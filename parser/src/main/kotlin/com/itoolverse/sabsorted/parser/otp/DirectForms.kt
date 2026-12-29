// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private val NOUNS = words("code pin password otp passcode कोड पिन पासवर्ड ओटीपी")
private val USE_OR_ENTER = words("use enter")
private val SHORT_NOUNS = words("code otp pin")
private val DELIVERY_KINDS = words("pickup delivery collection डिलीवरी पिकअप")
private val YOUR = words("your")
private val AAPKA = words("आपका aapka apka")
private val VERIFY_VERBS = Phrases("verify", "log in", "login", "sign in", "confirm", "continue")
private val VERIFY_HINDI = Phrases("सत्यापन के लिए")
private val VERIFY_HINGLISH = Phrases("verify karne ke liye", "login karne ke liye")
private val ENTER_HINDI = Phrases("दर्ज {karein}")
private val ENTER_HINGLISH = Phrases("daal~", "dal~")

private const val BEFORE_NOUN = 3
private const val AFTER_NOUN = 6
private const val AFTER_YOUR = 3
private const val LONGEST_LEAD = 4

/** The forms of RULE-58, which are enough alone to make a number a code. All stay within one sentence. */
internal class DirectForms(
    private val text: MessageText,
) {
    private val offers = hasOfferSignal(text)

    fun holds(code: Candidate): Boolean =
        isYourCode(code) ||
            yourCodeIs(code) ||
            useTo(code) ||
            kindOfCode(code) ||
            aapkaCodeHai(code) ||
            enterToVerify(code)

    // The word at [index] when it is in the sentence of [code].
    private fun at(
        index: Int,
        code: Candidate,
    ): String? =
        text.words
            .getOrNull(index)
            ?.takeIf { it.sentence == text.words[code.first].sentence }
            ?.text

    private fun isNoun(
        index: Int,
        code: Candidate,
    ): Boolean {
        val word = at(index, code)
        val before = text.words.getOrNull(index - 1)?.text
        val postal = word == "pin" && at(index + 1, code) == "code"
        return word in NOUNS && before !in OTHER_CODE_KINDS && !postal
    }

    // `N is your … code`.
    private fun isYourCode(code: Candidate): Boolean {
        val is1 = at(code.last + 1, code) == "is"
        val your = at(code.last + 2, code) in YOUR
        val first = code.last + AFTER_YOUR
        return is1 && your && (first..first + BEFORE_NOUN).any { isNoun(it, code) }
    }

    // `your … code … is N`.
    private fun yourCodeIs(code: Candidate): Boolean {
        if (at(code.first - 1, code) != "is") return false
        val end = code.first - 2
        return (end downTo end - AFTER_NOUN).any { noun ->
            isNoun(noun, code) && (noun - 1 downTo noun - 1 - BEFORE_NOUN).any { at(it, code) in YOUR }
        }
    }

    // `use N to verify`, and `use code N to` anything.
    private fun useTo(code: Candidate): Boolean {
        if (at(code.last + 1, code) != "to") return false
        val before = at(code.first - 1, code)
        val named = before in SHORT_NOUNS && at(code.first - 2, code) in USE_OR_ENTER
        return when {
            before in USE_OR_ENTER -> VERIFY_VERBS.at(text, code.last + 2) != null
            named -> !offers && isNoun(code.first - 1, code) && at(code.last + 2, code) != null
            else -> false
        }
    }

    // `pickup code N`.
    private fun kindOfCode(code: Candidate): Boolean {
        var noun = code.first - 1
        if (at(noun, code) in LINK_WORDS) noun--
        val coded = at(noun, code).let { it == "code" || it == TextFolding.fold("कोड") }
        val kind = at(noun - 1, code)
        val pickUp = kind == "up" && at(noun - 2, code) == "pick"
        return coded && (kind in DELIVERY_KINDS || pickUp)
    }

    // `आपका … कोड N है` and `N आपका … कोड है`, also in Latin letters.
    private fun aapkaCodeHai(code: Candidate): Boolean {
        val valueLast =
            at(code.last + 1, code) in HAI &&
                isNoun(code.first - 1, code) &&
                (code.first - 2 downTo code.first - 2 - BEFORE_NOUN).any { at(it, code) in AAPKA }
        val valueFirst =
            at(code.last + 1, code) in AAPKA &&
                (code.last + 2..code.last + 2 + BEFORE_NOUN).any { isNoun(it, code) && at(it + 1, code) in HAI }
        return valueLast || valueFirst
    }

    // `सत्यापन के लिए N दर्ज करें` and `verify karne ke liye N daalein`.
    private fun enterToVerify(code: Candidate): Boolean =
        (leads(VERIFY_HINDI, code) && ENTER_HINDI.at(text, code.last + 1) != null) ||
            (leads(VERIFY_HINGLISH, code) && ENTER_HINGLISH.at(text, code.last + 1) != null)

    private fun leads(
        phrase: Phrases,
        code: Candidate,
    ): Boolean =
        (code.first - LONGEST_LEAD until code.first).any { phrase.at(text, it)?.last == code.first - 1 } &&
            at(code.first - 1, code) != null

    private companion object {
        val HAI = words("hai है")
    }
}
