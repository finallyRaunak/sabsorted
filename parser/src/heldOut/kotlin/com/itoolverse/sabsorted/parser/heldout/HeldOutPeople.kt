// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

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
            ExpectedCategory.PEOPLE,
            "Reached home. Gate code changed, ring me when you are downstairs.",
        )
        message(
            ExpectedCategory.PEOPLE,
            "Can you lend me 2000 till Monday? Will return for sure.",
            Expected(amountPaise = paise("2000")),
            from = phoneSender(n = 207),
        )
        message(
            ExpectedCategory.PEOPLE,
            "Hi, I sent a 6 digit number to you by mistake. Please send it back quickly.",
            from = phoneSender(n = 208),
        )
        message(
            ExpectedCategory.PEOPLE,
            "👍",
            from = phoneSender(n = 209),
        )
        message(
            ExpectedCategory.PEOPLE,
            "Harbourlight reward points worth 4,850 rupees lapse tonight! Redeem: " +
                "http://harbourlight-points.example/r",
            Expected(amountPaise = paise("4850"), mayBeSpam = true, suspicious = true),
            from = phoneSender(n = 216),
        )
    } +
        family("talk-hl", Language.HINGLISH, phoneSender(n = 210)) {
            message(
                ExpectedCategory.PEOPLE,
                "Kal ki meeting 4 baje shift ho gayi, file leke aana.",
            )
            message(
                ExpectedCategory.PEOPLE,
                "Arre suno, chabi padosi ke paas rakh di hai.",
                from = phoneSender(n = 211),
            )
            message(
                ExpectedCategory.PEOPLE,
                "Mera naya ghar gali number 8 me hai, chai pe aao.",
                from = phoneSender(n = 212),
            )
        } +
        family("talk-hi", Language.HINDI, phoneSender(n = 213)) {
            message(
                ExpectedCategory.PEOPLE,
                "आज देर हो जाएगी, खाना खा लेना।",
            )
            message(
                ExpectedCategory.PEOPLE,
                "बच्चों की स्कूल फीस कल जमा करनी है, याद रखना।",
                from = phoneSender(n = 214),
            )
            message(
                ExpectedCategory.PEOPLE,
                "मेरी ट्रेन ५ नंबर प्लेटफ़ॉर्म पर आएगी।",
                from = phoneSender(n = 215),
            )
        }
