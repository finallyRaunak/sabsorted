// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Messages from people, and from strangers posing as someone else. */
val practicePeople: List<Draft> =
    family("person-chat-en", Language.ENGLISH, phoneSender(n = 1)) {
        message(
            ExpectedCategory.PEOPLE,
            "Are we still on for lunch at 1.30? Table is under my name.",
        )
        message(
            ExpectedCategory.PEOPLE,
            "New flat is B-204, third gate. Come after 6.",
            from = phoneSender(n = 2),
        )
        message(
            ExpectedCategory.PEOPLE,
            "My other number is ${phoneSender(n = 4)}, save it.",
            from = phoneSender(n = 3),
        )
        message(
            ExpectedCategory.PEOPLE,
            "Sent you Rs 500 for the cab, check once.",
            Expected(amountPaise = paise("500")),
            from = phoneSender(n = 5),
        )
        message(
            ExpectedCategory.PEOPLE,
            "Dear customer your Quillstone Bank account will be blocked today. Update KYC at" +
                " http://quillstone-kyc.example/u",
            Expected(mayBeSpam = true, suspicious = true),
            from = phoneSender(n = 106),
        )
        message(
            ExpectedCategory.PEOPLE,
            ".",
            from = phoneSender(n = 6),
        )
    } +
        family("person-chat-hl", Language.HINGLISH, phoneSender(n = 7)) {
            message(
                ExpectedCategory.PEOPLE,
                "Bhai kal 9 baje station pahunch jaana, train late nahi hogi.",
            )
            message(
                ExpectedCategory.PEOPLE,
                "Mummy ne bola doodh 2 packet le aana.",
                from = phoneSender(n = 8),
            )
            message(
                ExpectedCategory.PEOPLE,
                "Papa ka naya number ${phoneSender(n = 10)} hai.",
                from = phoneSender(n = 9),
            )
            message(
                ExpectedCategory.PEOPLE,
                "Aapka bijli connection aaj raat kat jayega. Turant officer ko call karein ${phoneSender(n = 108)}",
                Expected(mayBeSpam = true, suspicious = true),
                from = phoneSender(n = 107),
            )
            message(
                ExpectedCategory.PEOPLE,
                "Happy birthday Neha! Party kab de rahi ho?",
                from = phoneSender(n = 11),
            )
        } +
        family("person-chat-hi", Language.HINDI, phoneSender(n = 12)) {
            message(
                ExpectedCategory.PEOPLE,
                "दादी की दवा शाम को ले आना।",
            )
            message(
                ExpectedCategory.PEOPLE,
                "मैं 10 मिनट में पहुँच रही हूँ।",
                from = phoneSender(n = 13),
            )
            message(
                ExpectedCategory.PEOPLE,
                "कमरा नंबर 305 है, सीधे ऊपर आ जाना।",
                from = phoneSender(n = 14),
            )
            message(
                ExpectedCategory.PEOPLE,
                "आपका कॉपरकाइट बैंक खाता बंद होने वाला है। तुरंत ${phoneSender(n = 110)} पर कॉल करें।",
                Expected(mayBeSpam = true, suspicious = true),
                from = phoneSender(n = 109),
            )
        }
