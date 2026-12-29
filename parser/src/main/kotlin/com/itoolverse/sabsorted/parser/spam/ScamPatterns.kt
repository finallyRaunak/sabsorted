// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The scam patterns of RULE-40, one function for each row of its table, with the words of that row.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.timesIn

internal val SCAM_PATTERNS =
    listOf(
        SpamPattern(SpamFinding.ACCOUNT_THREAT, EVERY_STOP, ::isAccountThreat),
        SpamPattern(SpamFinding.POWER_CUT, EVERY_STOP, ::isPowerCut),
        SpamPattern(SpamFinding.PRIZE, EVERY_STOP, ::isPrize),
        SpamPattern(SpamFinding.EASY_MONEY, SELLING_STOPS, ::isEasyMoney),
        SpamPattern(SpamFinding.APP_FILE, EVERY_STOP, ::isAppFile),
    )

// SCAM-1
private val OWNERS = setOf("your", "aapka", "aapki", "आपका", "आपकी")
private val CARDS = setOf("card", "कार्ड")

// Compared as folded words, so none is written with a nukta.
private val THINGS = setOf("account", "a/c", "kyc", "sim", "wallet", "खाता", "केवाईसी", "khata", "सिम")

// Spellings that shops and relatives use as much as scams do: they count only with a KYC word and a link.
private val OTHER_OWNERS = setOf("aapke", "apka", "apki", "apke", "आपके")
private val OTHER_THINGS = setOf("netbanking", "खाते", "khate", "अकाउंट", "वॉलेट")

// `banking` is the reader's only as net banking: an exam or a course is not.
private val BANKING = setOf("banking", "बैंकिंग")
private val NET = setOf("net", "नेट")
private const val OWNER_GAP = 2

// What may stand between the owner and a card: `your debit card`, but not `your gym card`.
private val CARD_KINDS =
    setOf(
        "debit",
        "credit",
        "atm",
        "bank",
        "pan",
        "sim",
        "aadhaar",
        "aadhar",
        "डेबिट",
        "क्रेडिट",
        "एटीएम",
        "बैंक",
        "पैन",
        "सिम",
        "आधार",
    )
private val NOT_A_CARD = setOf("payment", "machine", "holder", "reader")

// Advice about a lost card, or a block that the reader is told to ask for.
private val CARD_ADVICE =
    Phrases(
        "खो गया",
        "खो गई",
        "खो गयी",
        "खो जाए",
        "गुम",
        "चोरी",
        "kho gaya",
        "kho gayi",
        "kho jaye",
        "gum",
        "chori",
        "ब्लॉक करवा~",
        "ब्लॉक करा~",
        "ब्लॉक करवायें",
        "ब्लॉक करायें",
        "block karwa~",
        "block kara~",
    )

// A shop's ledger: what is still owed on a khata, with no papers asked for.
private val LEDGER = Phrases("हिसाब", "बाकी", "hisab", "hisaab", "baki", "baaki")
private val PAPERS = Phrases("kyc", "केवाईसी")

private fun isAccountThreat(input: PatternInput): Boolean {
    val text = input.text
    val ledger = LEDGER.isIn(text) && !PAPERS.isIn(text)
    if (!input.hasLinkOrNumber || ledger || CARD_ADVICE.isIn(text)) return false
    val threats = Threats(text)
    val proven = input.hasLink && PAPERS.isIn(text)
    return text.words.indices.any {
        val owned = isOwned(text, it, OWNERS, THINGS) || (proven && isOwnedAsSpeltElsewhere(text, it))
        owned && threats.follows(it, proven)
    }
}

private fun isOwnedAsSpeltElsewhere(
    text: MessageText,
    at: Int,
): Boolean {
    val netBanking = text.words[at].text in BANKING && text.words.getOrNull(at - 1)?.text in NET
    val things = if (netBanking) OTHER_THINGS + BANKING else THINGS + OTHER_THINGS
    return isOwned(text, at, OWNERS + OTHER_OWNERS, things)
}

// Whether the word at [at] is one of [things] or a card, with one of [owners] shortly before.
private fun isOwned(
    text: MessageText,
    at: Int,
    owners: Set<String>,
    things: Set<String>,
): Boolean {
    val words = text.words
    val thing = words[at].text
    val card = thing in CARDS && words.getOrNull(at + 1)?.text !in NOT_A_CARD
    if (!card && thing !in things) return false
    return (maxOf(at - OWNER_GAP - 1, 0) until at).any {
        words[it].text in owners &&
            words[it].sentence == words[at].sentence &&
            (!card || it == at - 1 || words[at - 1].text in CARD_KINDS)
    }
}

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

// The cut must be the reader's and near, and not a notice of work.
private val AT_YOU_NOW =
    Phrases(
        "your",
        "aapka",
        "aapki",
        "आपका",
        "आपकी",
        "dear customer",
        "dear consumer",
        "प्रिय ग्राहक",
        "tonight",
        "today",
        "aaj raat",
        "aaj",
        "आज रात",
        "आज",
    )
private val NOTICE = Phrases("no disconnection", "planned", "our lane", "two flats")

// Between a tenant and a landlord a cut is talk about their own house.
private val TENANCY =
    Phrases("rent", "landlord", "tenant", "किराया", "किराये", "मकान मालिक", "makan malik", "kiraya", "kiraye")

private fun isPowerCut(input: PatternInput): Boolean {
    val text = input.text
    return input.hasLinkOrNumber &&
        POWER.isIn(text) &&
        DISCONNECTION.all(text).any { !isDenied(text, it) } &&
        UNPAID.isIn(text) &&
        (AT_YOU_NOW.isIn(text) || timesIn(text).isNotEmpty()) &&
        !NOTICE.isIn(text) &&
        !TENANCY.isIn(text)
}

// SCAM-3
private val WINNING =
    Phrases(
        "you won",
        "you have won",
        "your number has won",
        "winner of ₹",
        "आपने जीत{past}",
        "aapne jeet{past}",
    )

// Said at a fete or a society draw too: these count only with a link and a claim word.
private val WINNING_AT_A_LINK =
    Phrases(
        "you are the winner",
        "you are a winner",
        "you are winner",
        "you are the lucky winner",
        "you're the winner",
        "you're a winner",
        "aap winner",
        "आप winner",
        "आप विजेता",
    )

// A draw counts only when somebody is said to have won it.
private val DRAWS = Phrases("lottery", "lucky draw", "लॉटरी")
private val WON = Phrases("won", "winner", "selected", "jeet{past}", "जीत{past}")

// `kisi ne ... jeeti` is talk about somebody else.
private val SOMEBODY = Phrases("kisi", "किसी")
private val CLAIM = Phrases("claim", "क्लेम")
private const val PRIZE_PAISE = 100_000L

private fun isPrize(input: PatternInput): Boolean {
    val text = input.text
    val named = input.hasLink && CLAIM.isIn(text) && WINNING_AT_A_LINK.isIn(text)
    val won = named || WINNING.isIn(text) || (DRAWS.isIn(text) && WON.isIn(text))
    val large = text.words.any { word -> word.amount?.let { it.paise >= PRIZE_PAISE } == true }
    return won && large && !SOMEBODY.isIn(text) && input.hasLinkOrNumber && (input.hasLink || CLAIM.isIn(text))
}

// SCAM-4
private val EARN = setOf("earn", "kamao", "kamaye", "kamayein", "kamaiye", "कमाएं", "कमाओ", "कमाइए")
private val SPEAKERS = setOf("i", "we", "he", "she", "they")
private const val EARNING_REACH = 6
private val OFTEN =
    Phrases("daily", "per day", "a day", "रोज़", "roz", "part time", "work from home", "घर बैठे", "ghar baithe")

// Money that grows on money put in is a saving scheme's talk, not this pattern.
private val SAVING = Phrases("interest", "deposit", "ब्याज")

private fun isEasyMoney(input: PatternInput): Boolean =
    input.hasLinkOrNumber &&
        !SAVING.isIn(input.text) &&
        OFTEN.isIn(input.text) &&
        offersEarnings(input.text)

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
