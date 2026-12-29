// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private val NOUNS = words("code codes pin password otp passcode कोड पिन पासवर्ड ओटीपी")
private val PLAIN_NOUNS = words("code codes pin कोड पिन")
private val CODE_WORD = words("code कोड")

// The words after which `code 4821` is enough alone.
private val PLAIN_LEADS =
    words(
        "your the this gate door entry exit access start stop end ride trip visitor guest locker unlock " +
            "registration activation confirmation authorisation authorization handover return boarding " +
            "aapka आपका पंजीकरण गेट एंट्री",
    )
private val PIN_WORDS = words("pin पिन")
private val USE_OR_ENTER = words("use enter")
private val SHORT_NOUNS = words("code otp pin")
private val DELIVERY_KINDS = words("pickup delivery collection डिलीवरी पिकअप कलेक्शन")
private val YOUR = words("your")
private val AAPKA = words("आपका aapka apka")
private val HAI_WORDS = words("hai है")
private val OF_HINDI = words("ka का")
private val JOURNEYS = words("ride trip")
private val THE_OR_YOUR = words("the your")
private val COLLECTING = words("collect")
private const val COLLECT_WORDS = 5
private const val NOUN_IN_COLLECT = 3
internal val VERIFY_VERBS = Phrases("verify", "log in", "login", "sign in", "confirm", "continue")
internal val ACT_VERBS =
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
internal val VERIFY_HINDI = Phrases("सत्यापन के लिए", "सत्यापन हेतु", "लॉगिन के लिए", "लॉगिन हेतु")
private val VERIFY_HINGLISH =
    Phrases("verify karne ke liye", "login karne ke liye", "verification ke liye", "login ke liye")
private val ENTER_HINDI = Phrases("दर्ज {karein}", "डाल~")
private val ENTER_HINGLISH = Phrases("daal~", "dal~", "enter {karein}", "darj {karein}")

private const val BEFORE_NOUN = 3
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
    val postal = word in PIN_WORDS && at(index + 1, code) in CODE_WORD
    return word in NOUNS && !namesKind(index, OTHER_CODE_KINDS) && !postal
}

// Where the noun would stand: directly before the code, or before the `is` or `codes are` that leads to it.
private fun MessageText.nounBefore(code: Candidate): Int {
    val before = code.first - 1
    val word = at(before, code)
    val plural = word == "are" && at(before - 1, code) == "codes"
    return if (word in LINK_WORDS || plural) before - 1 else before
}

// Also `PIN for your visitor is N`.
private fun MessageText.plainNounBefore(code: Candidate): Int {
    val noun = nounBefore(code)
    // `PIN for your ride: N`, where the colon stands for `is`.
    val before = at(code.first - 1, code)
    val colon = before in JOURNEYS && ':' in between(code.first - 1, code.first)
    if (at(noun, code) in PLAIN_NOUNS || (before !in LINK_WORDS && !colon)) return noun
    val named = (noun - 1 downTo noun - BEFORE_NOUN).firstOrNull { at(it + 1, code) == "for" }
    return named ?: noun
}

private fun MessageText.leadsPlain(
    noun: Int,
    code: Candidate,
): Boolean {
    val lead = at(noun - 1, code)
    val checkIn = lead == "in" && at(noun - 2, code) == "check"
    val gatePass = lead == "pass" && at(noun - 2, code) == "gate"
    val afterColon = lead != null && ':' in between(noun - 1, noun)
    return lead == null || afterColon || lead in PLAIN_LEADS || checkIn || gatePass
}

private fun MessageText.leads(
    phrase: Phrases,
    code: Candidate,
): Boolean =
    (code.first - LONGEST_LEAD until code.first).any { phrase.at(this, it)?.last == code.first - 1 } &&
        at(code.first - 1, code) != null

// `आपका … कोड N है` and `N आपका … कोड है`, also in Latin letters.
private fun MessageText.aapkaCodeHai(code: Candidate): Int? {
    val valueLast =
        at(code.last + 1, code) in HAI_WORDS &&
            isNoun(code.first - 1, code) &&
            (code.first - 2 downTo code.first - 2 - BEFORE_NOUN).any { at(it, code) in AAPKA }
    if (valueLast) return code.first - 1
    val owned = at(code.last + 1, code) in AAPKA
    return (code.last + 2..code.last + 2 + BEFORE_NOUN).firstOrNull {
        owned && isNoun(it, code) && at(it + 1, code) in HAI_WORDS
    }
}

// `आपका … कोड है: N`.
private fun MessageText.aapkaCodeIs(code: Candidate): Int? {
    val noun = code.first - 2
    val stated = at(code.first - 1, code) in HAI_WORDS && at(noun, code) in CODE_WORD && isNoun(noun, code)
    val owned = stated && (noun - 1 downTo noun - BEFORE_NOUN).any { at(it, code) in AAPKA }
    return noun.takeIf { owned }
}

/** What [DirectForms.nounOf] says of a form that has no code word, as `use 4821 to verify`. */
private const val NO_NOUN = -1

/** The forms of RULE-58, which are enough alone to make a number a code. All stay within one sentence. */
internal class DirectForms(
    private val text: MessageText,
) {
    private val offersAnywhere = hasOfferSignal(text)
    private val offering = offerSentences(text)

    private fun offers(code: Candidate): Boolean = offersAnywhere || text.words[code.first].sentence in offering

    private val found = HashMap<Candidate, Int?>()

    /** Where the code word of the direct form stands, [NO_NOUN], or null when [code] is in no direct form. */
    fun nounOf(code: Candidate): Int? = found.getOrPut(code) { read(code) }

    private fun read(code: Candidate): Int? =
        isYourCode(code)
            ?: yourCodeIs(code)
            ?: useTo(code)
            ?: kindOfCode(code)
            ?: isKindOfCode(code)
            ?: plainCode(code)
            ?: codeToCollect(code)
            ?: text.aapkaCodeHai(code)
            ?: text.aapkaCodeIs(code)
            ?: NO_NOUN.takeIf { enterToVerify(code) }

    // `N is your … code`.
    private fun isYourCode(code: Candidate): Int? {
        val is1 = text.at(code.last + 1, code) == "is"
        val your = text.at(code.last + 2, code) in YOUR
        val first = code.last + AFTER_YOUR
        return (first..first + BEFORE_NOUN).firstOrNull { is1 && your && text.isNoun(it, code) }
    }

    // `your … code … is N`.
    private fun yourCodeIs(code: Candidate): Int? {
        if (text.at(code.first - 1, code) != "is") return null
        val end = code.first - 2
        return (end downTo end - AFTER_NOUN).firstOrNull { noun ->
            text.isNoun(noun, code) && (noun - 1 downTo noun - 1 - BEFORE_NOUN).any { text.at(it, code) in YOUR }
        }
    }

    // `use N to verify`, and `use code N to` anything.
    private fun useTo(code: Candidate): Int? {
        if (text.at(code.last + 1, code) != "to") return null
        val before = text.at(code.first - 1, code)
        val named = before in SHORT_NOUNS && text.at(code.first - 2, code) in USE_OR_ENTER
        val verb = code.last + 2
        return when {
            before in USE_OR_ENTER -> {
                val acts = !offers(code) && ACT_VERBS.at(text, verb) != null
                NO_NOUN.takeIf { acts || VERIFY_VERBS.at(text, verb) != null }
            }

            named -> {
                val any = !offers(code) && text.at(verb, code) != null
                (code.first - 1).takeIf { any && text.isNoun(it, code) }
            }

            else -> {
                null
            }
        }
    }

    // `N is pickup code`, `N is your delivery OTP`.
    private fun isKindOfCode(code: Candidate): Int? {
        var kind = code.last + 2
        if (text.at(kind, code) in YOUR) kind++
        val formed = text.at(code.last + 1, code) == "is" && text.at(kind, code) in DELIVERY_KINDS
        return (kind + 1).takeIf { formed && text.isNoun(it, code) }
    }

    // `pickup code N`, also with `pin`, `password` or `otp`.
    private fun kindOfCode(code: Candidate): Int? {
        val noun = text.nounBefore(code)
        val kind = text.at(noun - 1, code)
        val pickUp = kind == "up" && text.at(noun - 2, code) == "pick"
        // `delivery ka code`.
        val owned = kind in OF_HINDI && text.at(noun - 2, code) in DELIVERY_KINDS
        return noun.takeIf { text.isNoun(it, code) && (kind in DELIVERY_KINDS || pickUp || owned) }
    }

    // `N is the code to collect your report`.
    private fun codeToCollect(code: Candidate): Int? {
        val words = (1..COLLECT_WORDS).map { text.at(code.last + it, code) }
        val formed =
            words[0] == "is" && words[1] in THE_OR_YOUR && words[2] in CODE_WORD && words[3] == "to" &&
                words[4] in COLLECTING
        return (code.last + NOUN_IN_COLLECT).takeIf { formed }
    }

    // `code N`, `PIN: N` and `code is N`, at the start of a sentence or after a few words.
    private fun plainCode(code: Candidate): Int? {
        val noun = text.plainNounBefore(code)
        val named = text.at(noun, code) in PLAIN_NOUNS && text.isNoun(noun, code)
        val plain = named && code.shape != Shape.LETTERS && !offers(code)
        return noun.takeIf { plain && text.leadsPlain(it, code) }
    }

    // `सत्यापन के लिए N दर्ज करें` and `verify karne ke liye N daalein`.
    private fun enterToVerify(code: Candidate): Boolean =
        (text.leads(VERIFY_HINDI, code) && ENTER_HINDI.at(text, code.last + 1) != null) ||
            (text.leads(VERIFY_HINGLISH, code) && ENTER_HINGLISH.at(text, code.last + 1) != null)
}
