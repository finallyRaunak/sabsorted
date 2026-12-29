// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Messages from people, and from strangers posing as someone else. */
val practicePeople: List<Draft> =
    family("person-chat-en", Language.ENGLISH, phoneSender(n = 1)) {
        message(
            1,
            ExpectedCategory.PEOPLE,
            "Are we still on for lunch at 1.30? Table is under my name.",
        )
        message(
            2,
            ExpectedCategory.PEOPLE,
            "New flat is B-204, third gate. Come after 6.",
            from = phoneSender(n = 2),
        )
        message(
            3,
            ExpectedCategory.PEOPLE,
            "My other number is ${phoneSender(n = 4)}, save it.",
            from = phoneSender(n = 3),
        )
        message(
            4,
            ExpectedCategory.PEOPLE,
            "Sent you Rs 500 for the cab, check once.",
            Expected(amountPaise = paise("500")),
            from = phoneSender(n = 5),
        )
        message(
            5,
            ExpectedCategory.PEOPLE,
            "Dear customer your Quillstone Bank account will be blocked today. Update KYC at" +
                " http://quillstone-kyc.example/u",
            Expected(
                mayBeSpam = true,
                suspicious = true,
                warnings = setOf(Warning.SUSPICIOUS_LINK, Warning.SENDER_MISMATCH),
            ),
            from = phoneSender(n = 106),
        )
        message(
            6,
            ExpectedCategory.PEOPLE,
            ".",
            from = phoneSender(n = 6),
        )
    } +
        family("person-chat-hl", Language.HINGLISH, phoneSender(n = 7)) {
            message(
                7,
                ExpectedCategory.PEOPLE,
                "Bhai kal 9 baje station pahunch jaana, train late nahi hogi.",
            )
            message(
                8,
                ExpectedCategory.PEOPLE,
                "Mummy ne bola doodh 2 packet le aana.",
                from = phoneSender(n = 8),
            )
            message(
                9,
                ExpectedCategory.PEOPLE,
                "Papa ka naya number ${phoneSender(n = 10)} hai.",
                from = phoneSender(n = 9),
            )
            message(
                10,
                ExpectedCategory.PEOPLE,
                "Aapka bijli connection aaj raat kat jayega. Turant officer ko call karein ${phoneSender(n = 108)}",
                Expected(mayBeSpam = true),
                from = phoneSender(n = 107),
            )
            message(
                11,
                ExpectedCategory.PEOPLE,
                "Happy birthday Neha! Party kab de rahi ho?",
                from = phoneSender(n = 11),
            )
        } +
        family("person-chat-hi", Language.HINDI, phoneSender(n = 12)) {
            message(
                12,
                ExpectedCategory.PEOPLE,
                "दादी की दवा शाम को ले आना।",
            )
            message(
                13,
                ExpectedCategory.PEOPLE,
                "मैं 10 मिनट में पहुँच रही हूँ।",
                from = phoneSender(n = 13),
            )
            message(
                14,
                ExpectedCategory.PEOPLE,
                "कमरा नंबर 305 है, सीधे ऊपर आ जाना।",
                from = phoneSender(n = 14),
            )
            message(
                15,
                ExpectedCategory.PEOPLE,
                "आपका कॉपरकाइट बैंक खाता बंद होने वाला है। तुरंत ${phoneSender(n = 110)} पर कॉल करें।",
                Expected(mayBeSpam = true, suspicious = true, warnings = setOf(Warning.SENDER_MISMATCH)),
                from = phoneSender(n = 109),
            )
        }
