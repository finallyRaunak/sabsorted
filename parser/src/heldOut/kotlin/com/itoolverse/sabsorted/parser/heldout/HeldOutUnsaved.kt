// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

import com.itoolverse.sabsorted.parser.fixtures.corpus.Draft
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.corpus.family
import com.itoolverse.sabsorted.parser.fixtures.corpus.paise
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Held-out messages from numbers that are not saved, at home and abroad. */
val heldOutUnsaved: List<Draft> =
    family("stranger-en", Language.ENGLISH, phoneSender(n = 220)) {
        message(
            15,
            ExpectedCategory.PEOPLE,
            "Tomorrow's review is online as I am at home. Use this room:" +
                " https://rooms.example/r-42",
        )
        message(
            16,
            ExpectedCategory.PEOPLE,
            "Dear parent, ID cards are being given out till Thursday. No classes on Friday. -" +
                " Hill View School",
            from = phoneSender(n = 221),
        )
        message(
            17,
            ExpectedCategory.PEOPLE,
            "Accounts team: for your first salary we need a copy of your bank passbook. Drop it" +
                " at desk 4 today.",
            from = phoneSender(n = 222),
        )
        message(
            18,
            ExpectedCategory.PEOPLE,
            "Painting the two rooms will cost Rs 6,500 including material. Can start Wednesday if" +
                " you agree.",
            Expected(amountPaise = paise("6500")),
            from = phoneSender(n = 223),
        )
        message(
            11,
            ExpectedCategory.ORDERS,
            "Lakeside Hostel: your booking for 12 Jan is confirmed. Reception is open all night.",
            from = foreignSender(n = 12),
        )
    } +
        family("stranger-hl", Language.HINGLISH, phoneSender(n = 224)) {
            message(
                19,
                ExpectedCategory.PEOPLE,
                "Aunty, Chintu ko drawing me second prize mila hai, kal certificate lene aa jaiyega.",
            )
            message(
                20,
                ExpectedCategory.PEOPLE,
                "Society wale bol rahe hain kal subah 2 ghante bijli nahi rahegi, tanki bhar lena.",
                from = phoneSender(n = 225),
            )
        } +
        family("stranger-hi", Language.HINDI, foreignSender(n = 11)) {
            message(
                21,
                ExpectedCategory.PEOPLE,
                "मैं अगले महीने घर आ रहा हूँ, कुछ मँगवाना हो तो बताना।",
            )
        }
