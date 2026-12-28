// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Ordinary messages from numbers that are not saved, at home and abroad. None is spam. */
val practiceUnsaved: List<Draft> =
    family("unsaved-en", Language.ENGLISH, phoneSender(n = 20)) {
        message(
            19,
            ExpectedCategory.PEOPLE,
            "I am logging in from home on Thursday, so the stand-up moves to 10. Join here:" +
                " https://call.acme-team.example/standup",
        )
        message(
            20,
            ExpectedCategory.PEOPLE,
            "Green Valley School: your child's ID card has reached the office, please collect it." +
                " The school stays shut this Friday for repairs.",
            from = phoneSender(n = 21),
        )
        message(
            21,
            ExpectedCategory.PEOPLE,
            "HR desk here. We still do not have your bank account number for this month's salary." +
                " Please bring a cancelled cheque by Wednesday.",
            from = phoneSender(n = 22),
        )
    } +
        family("unsaved-hl", Language.HINGLISH, phoneSender(n = 23)) {
            message(
                22,
                ExpectedCategory.PEOPLE,
                "Badhai ho! Aapki beti ne school quiz me pehla prize jeeta, Rs 750 ka voucher. Kal" +
                    " assembly me zaroor aaiye.",
                Expected(amountPaise = paise("750")),
            )
            message(
                23,
                ExpectedCategory.PEOPLE,
                "Sir, bathroom ki pipe badalne ka 1800 rupaye lagega, saamaan alag. Theek ho to" +
                    " Sunday aa jaunga.",
                Expected(amountPaise = paise("1800")),
                from = phoneSender(n = 24),
            )
        } +
        family("unsaved-hi", Language.HINDI, phoneSender(n = 25)) {
            message(
                24,
                ExpectedCategory.PEOPLE,
                "सोसाइटी सूचना: मरम्मत के कारण शनिवार को 11 से 1 बजे तक बिजली बंद रहेगी। लिफ़्ट का" +
                    " काम पहले निपटा लें।",
            )
        } +
        family("abroad-en", Language.ENGLISH, foreignSender(n = 1)) {
            message(
                25,
                ExpectedCategory.PEOPLE,
                "Landed safely. Will video call once I reach the hostel.",
            )
            message(
                16,
                ExpectedCategory.ORDERS,
                "Your room booking at Seaview Guest House is confirmed for 3 Dec. Check-in from 2 pm.",
                from = foreignSender(n = 2),
            )
        }
