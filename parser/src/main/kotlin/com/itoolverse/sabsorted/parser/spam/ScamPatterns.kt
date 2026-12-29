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
private val OWNERS = setOf("your", "aapka", "aapki", "aapke", "apka", "apki", "apke", "आपका", "आपकी", "आपके")
private val CARDS = setOf("card", "कार्ड")

// Compared as folded words, so none is written with a nukta.
private val THINGS =
    setOf("account", "a/c", "kyc", "sim", "wallet", "netbanking", "खाता", "खाते", "khata", "khate") +
        setOf("अकाउंट", "वॉलेट", "केवाईसी", "सिम")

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

// A shop's ledger: what is still owed on a khata, with no link and no papers asked for.
private val LEDGER = Phrases("हिसाब", "बाकी", "hisab", "hisaab", "baki", "baaki")
private val PAPERS = Phrases("kyc", "केवाईसी")

private fun isAccountThreat(input: PatternInput): Boolean {
    val text = input.text
    val ledger = !input.hasLink && LEDGER.isIn(text) && !PAPERS.isIn(text)
    if (!input.hasLinkOrNumber || ledger || CARD_ADVICE.isIn(text)) return false
    val threats = Threats(text)
    return text.words.indices.any { isOwned(text, it) && threats.follows(it) }
}

// Whether the word at [at] is one of the things, with `your` or the like shortly before.
private fun isOwned(
    text: MessageText,
    at: Int,
): Boolean {
    val words = text.words
    val thing = words[at].text
    val card = thing in CARDS && words.getOrNull(at + 1)?.text !in NOT_A_CARD
    val netBanking = thing in BANKING && words.getOrNull(at - 1)?.text in NET
    if (!card && !netBanking && thing !in THINGS) return false
    return (maxOf(at - OWNER_GAP - 1, 0) until at).any {
        words[it].text in OWNERS &&
            words[it].sentence == words[at].sentence &&
            (!card || it == at - 1 || words[at - 1].text in CARD_KINDS)
    }
}

// SCAM-2
// `light` is an everyday English word, so it counts only as the reader's or as what is cut.
private val POWER =
    Phrases(
        "electricity",
        "power",
        "बिजली",
        "bijli",
        "aapki light",
        "apki light",
        "light cut",
        "light connection",
        "आपकी लाइट",
        "लाइट कट",
        "लाइट कनेक्शन",
    )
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
        "kategi",
        "katega",
        "cut ho {jayega}",
        "कट हो {jayega}",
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
        "jama nahin",
        "update nahin",
        "bakaya",
        "जमा नही",
        "अपडेट नही",
    )

// The cut must be the reader's and near, and not a notice of work.
private val AT_YOU_NOW =
    Phrases(
        "your",
        "aapka",
        "aapki",
        "आपका",
        "आपकी",
        "आपके",
        "apka",
        "apki",
        "apke",
        "aapke",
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
private val NOTICE =
    Phrases(
        "no disconnection",
        "planned",
        "our lane",
        "two flats",
        "line work",
        "line ka kaam",
        "line ke kaam",
        "लाइन का काम",
        "लाइन के काम",
    )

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
private val DRAWS = Phrases("lottery", "lucky draw", "लॉटरी", "लकी ड्रॉ")
private val WON = Phrases("won", "winner", "selected", "jeet{past}", "जीत{past}", "विजेता")

// `kisi ne ... jeeti` is talk about somebody else.
private val SOMEBODY = Phrases("kisi", "किसी")
private val CLAIM = Phrases("claim", "क्लेम")
private const val PRIZE_PAISE = 100_000L

private fun isPrize(input: PatternInput): Boolean {
    val text = input.text
    val won = WINNING.isIn(text) || (DRAWS.isIn(text) && WON.isIn(text))
    val large = text.words.any { word -> word.amount?.let { it.paise >= PRIZE_PAISE } == true } || namesLakhs(text)
    return won && large && !SOMEBODY.isIn(text) && (input.hasLink || CLAIM.isIn(text))
}

// SCAM-5
private fun isAppFile(input: PatternInput): Boolean = input.links.any(::isAppFileLink)
