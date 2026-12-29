// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The scam patterns of RULE-40, one function for each row of its table, with the words of that row.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

internal val SCAM_PATTERNS =
    listOf(
        SpamPattern(SpamFinding.ACCOUNT_THREAT, ::isAccountThreat),
        SpamPattern(SpamFinding.POWER_CUT, ::isPowerCut),
        SpamPattern(SpamFinding.PRIZE, ::isPrize),
        SpamPattern(SpamFinding.EASY_MONEY, ::isEasyMoney),
        SpamPattern(SpamFinding.APP_FILE, ::isAppFile),
    )

// SCAM-1
private val OWNERS = setOf("your", "aapka", "aapki", "आपका", "आपकी")
private val ACCOUNTS = setOf("account", "a/c", "card")
private val OTHER_THINGS = setOf("kyc", "sim", "wallet", "खाता", "केवाईसी", "khata")
private const val OWNER_GAP = 2

// A bank's name and the kind of account often stand between: `your Nila Bank savings account`.
private const val OWNER_GAP_WITH_LINK = 4
private val STOPPED = Phrases("blocked", "suspended", "deactivated", "frozen", "ब्लॉक", "block ho")
private val EXPIRED = Phrases("expire", "expired")
private const val STOPPED_REACH = 5
private val CLOSED = Phrases("बंद हो", "बंद कर", "बंद {hoga}", "बंद {wala}", "band ho", "band {hoga}", "band {wala}")
private const val CLOSED_REACH = 3
private val AS_REQUESTED = Phrases("as requested")

// `not been blocked`, `ब्लॉक नहीं`: a denial is no threat.
private val DENIALS = setOf("not", "never")
private val DENIALS_AFTER = setOf("नहीं", "nahi", "nahin")
private const val DENIAL_REACH = 2

private fun isAccountThreat(input: PatternInput): Boolean {
    val text = input.text
    return input.hasLinkOrNumber &&
        !AS_REQUESTED.isIn(text) &&
        text.words.indices.any { isOwned(input, it) && isThreatened(text, it) }
}

// Whether the word at [at] is one of the things, with `your` or the like shortly before.
private fun isOwned(
    input: PatternInput,
    at: Int,
): Boolean {
    val words = input.text.words
    val thing = words[at].text
    val gap =
        when {
            thing in ACCOUNTS -> if (input.hasLink) OWNER_GAP_WITH_LINK else OWNER_GAP
            thing in OTHER_THINGS -> OWNER_GAP
            else -> return false
        }
    return (maxOf(at - gap - 1, 0) until at).any {
        words[it].text in OWNERS && words[it].sentence == words[at].sentence
    }
}

// Whether threat words follow the thing at [at] in its sentence.
private fun isThreatened(
    text: MessageText,
    at: Int,
): Boolean {
    fun follows(
        phrases: Phrases,
        reach: Int,
    ) = (at + 1..at + reach + 1).any {
        val found = phrases.at(text, it)
        found != null && text.words[it].sentence == text.words[at].sentence && !isDenied(text, found)
    }
    return follows(STOPPED, STOPPED_REACH) ||
        follows(CLOSED, CLOSED_REACH) ||
        (text.words[at].text == "kyc" && follows(EXPIRED, STOPPED_REACH))
}

private fun isDenied(
    text: MessageText,
    threat: Match,
): Boolean {
    fun word(at: Int) =
        text.words
            .getOrNull(at)
            ?.takeIf { it.sentence == text.words[threat.first].sentence }
            ?.text

    val before =
        (threat.first - DENIAL_REACH until threat.first).any { at ->
            val word = word(at)
            word != null && (word in DENIALS || word.endsWith("n't"))
        }
    return before || word(threat.last + 1) in DENIALS_AFTER
}

/** A threat word of SCAM-1 anywhere in the text, for the sender warning. */
internal fun hasThreatWord(text: MessageText): Boolean =
    STOPPED.isIn(text) ||
        CLOSED.isIn(text) ||
        (EXPIRED.isIn(text) && text.words.any { it.text == "kyc" })

// SCAM-2
private val POWER = Phrases("electricity", "power", "बिजली", "bijli")
private val DISCONNECTION =
    Phrases(
        "disconnected",
        "disconnection",
        "will be cut",
        "कट {jayega}",
        "कटेगी",
        "काट दी",
        "काट दिया",
        "kat {jayega}",
        "kaat di",
        "kaat diya",
    )
private val UNPAID =
    Phrases(
        "not paid",
        "unpaid",
        "not updated",
        "previous month bill",
        "pending bill",
        "बकाया",
        "जमा नहीं",
        "अपडेट नहीं",
        "jama nahi",
        "update nahi",
    )

private fun isPowerCut(input: PatternInput): Boolean =
    input.hasLinkOrNumber &&
        POWER.isIn(input.text) &&
        DISCONNECTION.all(input.text).any { !isDenied(input.text, it) } &&
        UNPAID.isIn(input.text)

// SCAM-3
private val WINNING =
    Phrases(
        "you won",
        "you have won",
        "your number has won",
        "lottery",
        "lucky draw",
        "आपने जीत{past}",
        "aapne jeet{past}",
        "लॉटरी",
    )
private val CLAIM = Phrases("claim", "क्लेम")

private fun isPrize(input: PatternInput): Boolean =
    input.hasAmount && WINNING.isIn(input.text) && (input.hasLink || CLAIM.isIn(input.text))

// SCAM-4
private val EARN = setOf("earn", "kamao", "kamaye", "kamayein", "kamaiye", "कमाएं", "कमाओ", "कमाइए")
private val SPEAKERS = setOf("i", "we", "he", "she", "they")
private const val EARNING_REACH = 6
private val OFTEN =
    Phrases("daily", "per day", "a day", "रोज़", "roz", "part time", "work from home", "घर बैठे", "ghar baithe")

private fun isEasyMoney(input: PatternInput): Boolean =
    input.hasLinkOrNumber && OFTEN.isIn(input.text) && offersEarnings(input.text)

// An earning word with an amount near it, unless it tells what somebody earns: `I earn`, `they now earn`.
private fun offersEarnings(text: MessageText): Boolean {
    var spokenIn = -1
    return text.words.indices.any { at ->
        val word = text.words[at]
        if (word.text.substringBefore('\'') in SPEAKERS) spokenIn = word.sentence
        word.text in EARN &&
            word.sentence != spokenIn &&
            (at - EARNING_REACH - 1..at + EARNING_REACH + 1).any {
                val near = text.words.getOrNull(it)
                near?.amount != null && near.sentence == word.sentence
            }
    }
}

// SCAM-5
private fun isAppFile(input: PatternInput): Boolean = input.links.any(::isAppFileLink)
