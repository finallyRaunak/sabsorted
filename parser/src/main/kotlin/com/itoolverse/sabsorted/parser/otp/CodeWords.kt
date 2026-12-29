// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.TextFolding
import com.itoolverse.sabsorted.parser.text.wordsBetween

// RULE-18.
private val STRONG =
    Phrases(
        "otp",
        "one time password",
        "one-time password",
        "one time pin",
        "verification code",
        "security code",
        "login code",
        "passcode",
        "ओटीपी",
        "वन टाइम पासवर्ड",
        "सत्यापन कोड",
    )

private val WEAK = Phrases("code", "pin", "password", "कोड", "पिन", "पासवर्ड")

private val USE =
    Phrases(
        "use",
        "enter",
        "share",
        "valid",
        "expires",
        "login",
        "log in",
        "sign in",
        "verify",
        "डाल~",
        "दर्ज",
        "साझा",
        "बता~",
        "मान्य",
        "लॉगिन",
        "daal~",
        "dal~",
        "bata~",
    )

// A warning that stands before the code word.
private val WARNS_AHEAD =
    Phrases(
        "never share",
        "do not share",
        "don't share",
        "dont share",
        "never asks for",
        "never ask for",
        "do not disclose",
        "don't disclose",
        "never disclose",
        "do not tell",
        "will not ask for",
        "not ask for a",
    )

// A warning that stands after the code word.
private val WARNS_BEHIND =
    Phrases(
        "साझा न {karein}",
        "साझा ना {karein}",
        "किसी को न बता~",
        "किसी को मत बता~",
        "kisi ko na bata~",
        "kisi ko mat bata~",
        "share na {karein}",
        "share mat {karein}",
    )

/** Words that make the `code` or `pin` after them a different thing (RULE-58). */
internal val OTHER_CODE_KINDS: Set<String> =
    (
        "pin postal zip area promo coupon offer discount referral employee customer student product branch " +
            "error ifsc पिन"
    ).split(' ').map(TextFolding::fold).toSet()

/** The words that say what follows them is the value, as in `OTP is 4821`. */
internal val LINK_WORDS: Set<String> = listOf("is", "hai", "है").map(TextFolding::fold).toSet()

// `अपना ओटीपी किसी को न बताएं` is a warning; `482915 आपका ओटीपी है, किसी को न बताएं` states the code.
private val STATES: Set<String> = listOf("hai", "है").map(TextFolding::fold).toSet()

private const val WARNING_REACH = 3

// `OTP, CVV or PIN`: how far apart the words of one warned list may stand.
private const val LIST_REACH = 2

/** One code word of a message. A [warned] one stands only in a warning. */
internal class CodeWord(
    val match: Match,
    val strong: Boolean,
    val warned: Boolean,
)

/** The code words of RULE-18, in the order of the text and never overlapping. */
internal class CodeWords(
    private val text: MessageText,
) {
    val all: List<CodeWord> = find()

    /** Whether there is a strong word that is not only a warning. */
    val hasStrong: Boolean = all.any { it.strong && !it.warned }

    /** Without one of these, a weak code word counts only in a direct form. */
    private val hasUseWord: Boolean = USE.isIn(text)

    /** The code words that can make a number near them a code. */
    val active: List<CodeWord> = all.filter { !it.warned && (it.strong || hasUseWord) }

    /** The code words that only warn. */
    val warnings: List<CodeWord> = all.filter { it.warned }

    private fun find(): List<CodeWord> {
        val strong = STRONG.all(text)
        val weak = WEAK.all(text).filterNot { isOtherKind(it.first) }
        val ahead = WARNS_AHEAD.all(text)
        val behind = WARNS_BEHIND.all(text)
        val found = ArrayList<CodeWord>()
        var covered = -1
        val inOrder = (strong.map { it to true } + weak.map { it to false }).sortedBy { it.first.first }
        for ((match, isStrong) in inOrder) {
            if (match.first <= covered) continue
            covered = match.last
            found.add(CodeWord(match, isStrong, isWarned(match, ahead, behind)))
        }
        return warnedAsLists(found)
    }

    // A warning about a list covers each code word in it, read forwards and then backwards.
    private fun warnedAsLists(found: List<CodeWord>): List<CodeWord> {
        val warned = BooleanArray(found.size) { found[it].warned }
        for (at in 1 until found.size) {
            warned[at] = warned[at] || (warned[at - 1] && listed(found[at - 1].match, found[at].match))
        }
        for (at in found.size - 2 downTo 0) {
            warned[at] = warned[at] || (warned[at + 1] && listed(found[at].match, found[at + 1].match))
        }
        return found.mapIndexed { at, word -> CodeWord(word.match, word.strong, warned[at]) }
    }

    // In one sentence, close together and with no number between.
    private fun listed(
        left: Match,
        right: Match,
    ): Boolean =
        text.words[left.first].sentence == text.words[right.first].sentence &&
            wordsBetween(left, right) <= LIST_REACH &&
            (left.last + 1 until right.first).none { at -> text.words[at].text.any(Char::isDigit) }

    // `pin code` is a postal code, `promo code` an offer: neither word of them is a code word.
    private fun isOtherKind(at: Int): Boolean {
        val word = text.words[at].text
        val before = text.words.getOrNull(at - 1)?.text
        val after = text.words.getOrNull(at + 1)?.text
        val blocked = before in OTHER_CODE_KINDS && word in CODE_NOUNS
        return blocked || (word in PIN && after in CODE)
    }

    private fun isWarned(
        word: Match,
        ahead: List<Match>,
        behind: List<Match>,
    ): Boolean {
        val sentence = text.words[word.first].sentence

        fun near(phrase: Match) =
            text.words[phrase.first].sentence == sentence && wordsBetween(phrase, word) <= WARNING_REACH
        val states = text.words.getOrNull(word.last + 1)?.text in STATES
        return ahead.any { it.last < word.first && near(it) } ||
            (!states && behind.any { it.first > word.last && near(it) })
    }

    private companion object {
        val PIN = listOf("pin", "पिन").map(TextFolding::fold).toSet()
        val CODE = listOf("code", "कोड").map(TextFolding::fold).toSet()
        val CODE_NOUNS = CODE + PIN
    }
}
