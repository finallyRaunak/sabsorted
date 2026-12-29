// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What keeps any pattern from matching: talk that no scam or bulk seller writes (RULE-40).
// Missing a scam is better than hiding a message from someone the person knows.
@file:Suppress("MatchingDeclarationName") // Named for what the file decides, not for its list type.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

internal enum class Stop(
    val words: Phrases,
) {
    QUESTION(Phrases("kya", "क्या")),
    SPEAKER(
        Phrases(
            "i",
            "i'm",
            "i've",
            "i'll",
            "i'd",
            "me",
            "my",
            "mine",
            "our",
            "main",
            "maine",
            "mera",
            "meri",
            "mere",
            "mujhe",
            "hum",
            "hamara",
            "hamari",
            "mujhko",
            "मुझको",
            "मैं",
            "मैंने",
            "मेरा",
            "मेरी",
            "मेरे",
            "मुझे",
            "हमारा",
            "हमारी",
            "हमारे",
        ),
    ),
    WE(Phrases("we", "we're", "we've", "we'll", "hame", "humein", "हम", "हमें")),
    FAMILY(
        Phrases(
            "mom",
            "mum",
            "mummy",
            "papa",
            "dad",
            "bhai",
            "bhaiya",
            "didi",
            "beta",
            "son",
            "daughter",
            "child",
            "child's",
            "kids",
            "teacher",
            "friend",
            "friends",
            "yaar",
            "मम्मी",
            "पापा",
            "भाई",
            "दीदी",
            "बेटा",
            "beti",
            "बेटी",
            "भैया",
            "भइया",
        ),
    ),

    /** A local place, or a reason that only a local sender gives. */
    LOCAL(
        Phrases(
            "school",
            "panchayat",
            "पंचायत",
            "सोसाइटी",
            "dukaan",
            "dukan",
            "दुकान",
            "library",
            "gym",
            "club",
            "society",
            "parking",
            "attendance",
            "hostel",
            "clinic",
            "shop",
            "fee",
            "fees",
            "classes",
            "class",
            "coaching",
            "course",
            "scholarship",
            "tuition",
            "maintenance",
            "repair",
            "canteen",
            "menu",
            "office",
            "colony",
            "apartment",
            "mandir",
            "temple",
            "church",
            "masjid",
            "मंदिर",
            "मस्जिद",
            "गुरुद्वारा",
            "चर्च",
            "gurudwara",
            "भंडारा",
            "भंडारे",
            "mandal",
            "मंडल",
            "समिति",
            "samiti",
            "trust",
            "ngo",
            "garage",
            "auction",
            "hospital",
            "अस्पताल",
            "मरम्मत",
            "स्कूल",
            "फीस",
            "visit your branch",
            "come to",
            "as you asked",
            "as requested",
            "as per your request",
        ),
    ),
}

// A bank or a biller says `we` too, so only the threats and prizes stop at it.
internal val EVERY_STOP = setOf(Stop.QUESTION, Stop.SPEAKER, Stop.WE, Stop.FAMILY, Stop.LOCAL)
internal val SELLING_STOPS = EVERY_STOP - Stop.WE

/** Which of the stops the message has. */
internal fun stopsIn(text: MessageText): Set<Stop> =
    Stop.entries.filterTo(HashSet()) { it.words.isIn(text) || (it == Stop.QUESTION && hasQuestionMark(text)) }

// A `?` that ends a sentence, not the one that starts the query of a link.
private fun hasQuestionMark(text: MessageText): Boolean {
    val cased = text.cased
    return cased.indices.any { cased[it] == '?' && cased.getOrNull(it + 1)?.isLetterOrDigit() != true }
}
