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
        "otps",
        "one time password",
        "one-time password",
        "one time pin",
        "verification code",
        "security code",
        "login code",
        "passcode",
        "dac",
        "delivery authentication code",
        "ओटीपी",
        "वन टाइम पासवर्ड",
        "वन टाइम पिन",
        "सत्यापन कोड",
        "वेरिफिकेशन कोड",
        "सिक्योरिटी कोड",
        "लॉगिन कोड",
    )

private val WEAK = Phrases("code", "codes", "pin", "password", "कोड", "पिन", "पासवर्ड")

internal val USE =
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
        "वैध",
        "उपयोग",
        "इस्तेमाल",
        "प्रयोग",
        "upyog",
        "istemal",
        "istemaal",
        "darj",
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
        "never calls for",
        "never call for",
        "never calls asking for",
        "never ask for",
        "never asks for",
        "will never ask",
    )

// As above. Messages with these often state the code on its own, as `482915. Do not reveal OTP`.
private val ALSO_WARNS_AHEAD = Phrases("do not reveal", "don't reveal", "never reveal", "never asks", "never ask")

// Warnings that hold the code word itself.
private val WARNS_ACROSS =
    Phrases(
        "without otp",
        "without an otp",
        "without any otp",
        "without your otp",
        "beware of otp",
        "beware of fake otp",
        "beware of sharing otp",
    )

// `kisi ko OTP na batayein`: the code word stands between whom not to tell and the telling.
private val NOBODY = Phrases("किसी को", "kisi ko")
private val NOT_TOLD =
    Phrases("न बता~", "ना बता~", "मत बता~", "na bata~", "mat bata~", "साझा न {karein}", "share na {karein}")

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
            "error status ifsc पिन"
    ).split(' ').map(TextFolding::fold).toSet()

// These name the code also as a label, as in `Error: code 5003`.
private val ACROSS_COLON: Set<String> =
    listOf("error", "promo", "status", "coupon", "offer").map(TextFolding::fold).toSet()

/**
 * Whether the word before [at], in its sentence, is one of [kinds] that names what stands there. A
 * colon ends a name, except after a word that works as a label.
 */
internal fun MessageText.namesKind(
    at: Int,
    kinds: Set<String>,
): Boolean {
    val before = words.getOrNull(at - 1) ?: return false
    val kind = before.text
    val named = kind in kinds && before.sentence == words[at].sentence
    return named && (kind in ACROSS_COLON || ':' !in between(at - 1, at))
}

/** The words that say what follows them is the value, as in `OTP is 4821`. */
internal val LINK_WORDS: Set<String> = listOf("is", "hai", "है").map(TextFolding::fold).toSet()

// `अपना ओटीपी किसी को न बताएं` is a warning; `482915 आपका ओटीपी है, किसी को न बताएं` states the code.
private val STATES: Set<String> = listOf("hai", "है").map(TextFolding::fold).toSet()

private const val WARNING_REACH = 3

// `this OTP`, `ye code`: the warning speaks of the code that was sent.
private val THIS = listOf("this", "यह", "ये", "ye", "yeh", "इस").map(TextFolding::fold).toSet()
private val KO = listOf("ko", "को").map(TextFolding::fold).toSet()

/** One code word of a message. A [warned] one stands only in a warning. */
internal class CodeWord(
    val match: Match,
    val strong: Boolean,
    /** Stands in a warning that comes before it, or after it. */
    val warnedAhead: Boolean = false,
    val warnedBehind: Boolean = false,
    /** The warning is one that a stated code often stands beside. */
    val besideACode: Boolean = false,
) {
    val warned: Boolean get() = warnedAhead || warnedBehind
}

/** The code words of RULE-18, in the order of the text and never overlapping. */
internal class CodeWords(
    private val text: MessageText,
) {
    val all: List<CodeWord> = find()

    /** Whether there is a strong word that is not only a warning. */
    val hasStrong: Boolean = all.any { it.strong && !it.warned }

    /** Without one of these, a weak code word counts only in a direct form. */
    val hasUseWord: Boolean = USE.isIn(text)

    /** The code words that can make a number near them a code. */
    val active: List<CodeWord> = all.filter { !it.warned && (it.strong || hasUseWord) }

    /** `DAC` is the one strong word there is. */
    val onlyDac: Boolean =
        all.filter { it.strong }.let { found ->
            found.isNotEmpty() &&
                found.all { text.words[it.match.first].text == "dac" }
        }

    val unwarned: List<CodeWord> = all.filterNot { it.warned }

    /** `PIN` on its own, which also closes an address. */
    fun isBarePin(word: CodeWord): Boolean =
        word.match.first == word.match.last && text.words[word.match.first].text in PIN

    /** The code words that only warn. */
    val warnings: List<CodeWord> = all.filter { it.warned }

    /** Every code word only warns, and one warning speaks of `this` code. */
    val warnsOfThisCode: Boolean =
        all.isNotEmpty() && all.all { it.warned } && all.any { it.besideACode || speaksOfThis(it.match) }

    /** Whether warnings alone may still mean a stated number: of `this` code, or [proven] by its label. */
    fun meansStated(proven: Boolean): Boolean = warnsOfThisCode || (proven && all.isNotEmpty() && unwarned.isEmpty())

    private fun speaksOfThis(word: Match): Boolean {
        val before = text.words.getOrNull(word.first - 1)?.text
        val after = text.words.getOrNull(word.last + 1)?.text
        return before in THIS || (before == "is" && after in KO)
    }

    private fun find(): List<CodeWord> {
        val strong = STRONG.all(text)
        val weak = WEAK.all(text).filterNot { isOtherKind(it.first) }
        val ahead = WARNS_AHEAD.all(text)
        val behind = WARNS_BEHIND.all(text)
        val also = ALSO_WARNS_AHEAD.all(text)
        val across = WARNS_ACROSS.all(text)
        val nobody = NOBODY.all(text)
        val notTold = NOT_TOLD.all(text)
        val found = ArrayList<CodeWord>()
        var covered = -1
        val inOrder = (strong.map { it to true } + weak.map { it to false }).sortedBy { it.first.first }
        for ((match, isStrong) in inOrder) {
            if (match.first <= covered) continue
            covered = match.last
            val older = isWarnedAhead(match, ahead)
            val olderBehind = isWarnedBehind(match, behind)
            val newAhead = isWarnedAhead(match, also) || across.any { match.first > it.first && match.last <= it.last }
            val between = isWarnedAhead(match, nobody) && isWarnedBehind(match, notTold)
            found.add(
                CodeWord(
                    match,
                    isStrong,
                    warnedAhead = older || newAhead,
                    warnedBehind = olderBehind || between,
                    besideACode = (newAhead && !older) || (between && !olderBehind),
                ),
            )
        }
        return warnedAsLists(found)
    }

    // A warning about a list covers each code word in it. It reads backwards only when the
    // warning stands after the words.
    private fun warnedAsLists(found: List<CodeWord>): List<CodeWord> {
        val ahead = BooleanArray(found.size) { found[it].warnedAhead }
        val behind = BooleanArray(found.size) { found[it].warnedBehind }
        for (at in 1 until found.size) {
            ahead[at] = ahead[at] || (ahead[at - 1] && listed(found[at - 1], found[at]))
        }
        for (at in found.size - 2 downTo 0) {
            behind[at] = behind[at] || (behind[at + 1] && listed(found[at], found[at + 1]))
        }
        return found.mapIndexed { at, word ->
            CodeWord(word.match, word.strong, ahead[at], behind[at], word.besideACode)
        }
    }

    private fun listed(
        left: CodeWord,
        right: CodeWord,
    ): Boolean = text.isList(left.match.last, right.match.first)

    // `pin code` is a postal code, `promo code` an offer: neither word of them is a code word.
    private fun isOtherKind(at: Int): Boolean {
        val word = text.words[at].text
        val after = text.words.getOrNull(at + 1)?.text
        val blocked = text.namesKind(at, OTHER_CODE_KINDS) && word in CODE_NOUNS
        return blocked || (word in PIN && after in CODE)
    }

    private fun isWarnedAhead(
        word: Match,
        phrases: List<Match>,
    ): Boolean = phrases.any { it.last < word.first && near(it, word) }

    private fun isWarnedBehind(
        word: Match,
        phrases: List<Match>,
    ): Boolean {
        val states = text.words.getOrNull(word.last + 1)?.text in STATES
        return !states && phrases.any { it.first > word.last && near(it, word) }
    }

    private fun near(
        phrase: Match,
        word: Match,
    ): Boolean =
        text.words[phrase.first].sentence == text.words[word.first].sentence &&
            wordsBetween(phrase, word) <= WARNING_REACH

    private companion object {
        val PIN = listOf("pin", "पिन").map(TextFolding::fold).toSet()
        val CODE = listOf("code", "codes", "कोड").map(TextFolding::fold).toSet()
        val CODE_NOUNS = CODE + PIN
    }
}
