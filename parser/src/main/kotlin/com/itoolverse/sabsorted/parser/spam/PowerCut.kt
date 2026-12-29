// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The scam patterns of RULE-40, one function for each row of its table, with the words of that row.

// The words of SCAM-2. Neighbours speak of cuts and unpaid bills too, so the spellings beyond the table's
// count only for a cut with its hour: tonight or a clock time.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases
import com.itoolverse.sabsorted.parser.text.timesIn

/**
 * What has to be said for a power cut to be the reader's: the supply, the cut and the unpaid bill, and that
 * it is the reader's and near, not a notice of work. Each may be in any of its lists.
 */
private class CutWords(
    val power: List<Phrases>,
    val disconnection: List<Phrases>,
    val unpaid: List<Phrases>,
    val reader: List<Phrases>,
) {
    fun saidIn(text: MessageText): Boolean =
        power.any { it.isIn(text) } &&
            disconnection.any { words -> words.all(text).any { !isDenied(text, it) } } &&
            unpaid.any { it.isIn(text) } &&
            (reader.any { it.isIn(text) } || timesIn(text).isNotEmpty())

    operator fun plus(other: CutWords) =
        CutWords(
            power + other.power,
            disconnection + other.disconnection,
            unpaid + other.unpaid,
            reader + other.reader,
        )
}

private val TABLE_WORDS =
    CutWords(
        power = listOf(Phrases("electricity", "power", "बिजली", "bijli")),
        disconnection =
            listOf(
                Phrases("disconnected", "disconnection", "will be cut", "कट {jayega}", "कटेगी", "काट दी", "काट दिया"),
                Phrases("kat {jayega}", "kaat di", "kaat diya"),
            ),
        unpaid =
            listOf(
                Phrases("not paid", "unpaid", "not updated", "previous month bill", "pending bill", "बकाया"),
                Phrases("जमा नहीं", "अपडेट नहीं", "jama nahi", "update nahi"),
            ),
        reader =
            listOf(
                Phrases("your", "aapka", "aapki", "आपका", "आपकी", "dear customer", "dear consumer", "प्रिय ग्राहक"),
                Phrases("tonight", "today", "aaj raat", "aaj", "आज रात", "आज"),
            ),
    )

// `light` is an everyday English word, so it counts only as the reader's or as what is cut.
private val OTHER_SPELLINGS =
    CutWords(
        power =
            listOf(
                Phrases("aapki light", "apki light", "light cut", "light connection"),
                Phrases("आपकी लाइट", "लाइट कट", "लाइट कनेक्शन"),
            ),
        disconnection = listOf(Phrases("kategi", "katega", "cut ho {jayega}", "कट हो {jayega}")),
        unpaid = listOf(Phrases("jama nahin", "update nahin", "bakaya", "जमा नही", "अपडेट नही")),
        reader = listOf(Phrases("आपके", "apka", "apki", "apke", "aapke")),
    )
private val ALL_WORDS = TABLE_WORDS + OTHER_SPELLINGS

private val TONIGHT = Phrases("tonight", "aaj raat", "आज रात")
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

internal fun isPowerCut(input: PatternInput): Boolean {
    val text = input.text
    if (!input.hasLinkOrNumber || NOTICE.isIn(text) || TENANCY.isIn(text)) return false
    val withItsHour = TONIGHT.isIn(text) || timesIn(text).isNotEmpty()
    return TABLE_WORDS.saidIn(text) || (withItsHour && ALL_WORDS.saidIn(text))
}
