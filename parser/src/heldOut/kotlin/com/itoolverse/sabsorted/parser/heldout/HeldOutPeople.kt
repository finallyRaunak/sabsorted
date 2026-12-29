// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.corpus.Draft
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.corpus.family
import com.itoolverse.sabsorted.parser.fixtures.corpus.on
import com.itoolverse.sabsorted.parser.fixtures.corpus.paise
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Held-out messages from people and strangers. */
val heldOutPeople: List<Draft> =
    family("talk-en", Language.ENGLISH, phoneSender(n = 206)) {
        message(
            1,
            ExpectedCategory.PEOPLE,
            "Reached home. Gate code changed, ring me when you are downstairs.",
        )
        message(
            2,
            ExpectedCategory.PEOPLE,
            "Can you lend me 2000 till Monday? Will return for sure.",
            Expected(amountPaise = paise("2000")),
            from = phoneSender(n = 207),
        )
        message(
            3,
            ExpectedCategory.PEOPLE,
            "Hi, I sent a 6 digit number to you by mistake. Please send it back quickly.",
            Expected(mayBeSpam = true, suspicious = true),
            from = phoneSender(n = 208),
        )
        message(
            4,
            ExpectedCategory.PEOPLE,
            "👍",
            from = phoneSender(n = 209),
        )
        message(
            5,
            ExpectedCategory.PEOPLE,
            "Harbourlight reward points worth 4,850 rupees lapse tonight! Redeem: " +
                "http://harbourlight-points.example/r",
            Expected(
                amountPaise = paise("4850"),
                mayBeSpam = true,
                suspicious = true,
                warnings = setOf(Warning.SENDER_MISMATCH, Warning.SUSPICIOUS_LINK),
            ),
            from = phoneSender(n = 216),
        )
    } +
        family("talk-hl", Language.HINGLISH, phoneSender(n = 210)) {
            message(
                6,
                ExpectedCategory.PEOPLE,
                "Kal ki meeting 4 baje shift ho gayi, file leke aana.",
            )
            message(
                7,
                ExpectedCategory.PEOPLE,
                "Arre suno, chabi padosi ke paas rakh di hai.",
                from = phoneSender(n = 211),
            )
            message(
                8,
                ExpectedCategory.PEOPLE,
                "Mera naya ghar gali number 8 me hai, chai pe aao.",
                from = phoneSender(n = 212),
            )
        } +
        family("talk-hi", Language.HINDI, phoneSender(n = 213)) {
            message(
                9,
                ExpectedCategory.PEOPLE,
                "आज देर हो जाएगी, खाना खा लेना।",
            )
            message(
                10,
                ExpectedCategory.PEOPLE,
                "बच्चों की स्कूल फीस कल जमा करनी है, याद रखना।",
                from = phoneSender(n = 214),
            )
            message(
                11,
                ExpectedCategory.PEOPLE,
                "मेरी ट्रेन ५ नंबर प्लेटफ़ॉर्म पर आएगी।",
                from = phoneSender(n = 215),
            )
        }
