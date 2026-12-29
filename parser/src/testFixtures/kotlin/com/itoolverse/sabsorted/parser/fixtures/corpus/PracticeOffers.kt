// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Promotions of the practice set. */
val practiceOffers: List<Draft> =
    family("offer-promo-en", Language.ENGLISH, businessSender("DMTHRD", SenderType.PROMOTIONAL)) {
        message(
            1,
            ExpectedCategory.OFFERS,
            "Winter racks are open at Threadloom. Flat 40% off till Sunday. Shop:" +
                " https://threadloom.example/w",
        )
        message(
            2,
            ExpectedCategory.OFFERS,
            "Cravings? MunchMitra takes Rs 120 off orders above Rs 399 today. To stop, reply" +
                " STOP.",
            Expected(amountPaise = paise("120")),
            from = businessSender("DMMNCH", SenderType.PROMOTIONAL),
        )
        message(
            3,
            ExpectedCategory.OFFERS,
            "You are pre-approved for a Quillstone personal loan of up to Rs 5 lakh. Apply in the" +
                " app.",
            Expected(amountPaise = paise("500000")),
            from = businessSender("DMQUIL", SenderType.PROMOTIONAL),
        )
        message(
            4,
            ExpectedCategory.OFFERS,
            "Add Voxwave caller tunes free for 30 days.",
            from = businessSender("DMVOXW", SenderType.SERVICE),
        )
        message(
            16,
            ExpectedCategory.PEOPLE,
            "BIG sale!! Flats near ring road from Rs 1.2 crore. Site visit free, call now.",
            Expected(amountPaise = paise("12000000"), mayBeSpam = true),
            from = phoneSender(n = 102),
        )
    } +
        family("offer-promo-hl", Language.HINGLISH, businessSender("009876", SenderType.PROMOTIONAL)) {
            message(
                6,
                ExpectedCategory.OFFERS,
                "Sirf aaj! CineNook par ek ticket ke saath ek free. Jaldi book karein.",
            )
            message(
                7,
                ExpectedCategory.OFFERS,
                "ZippyBasket dhamaka: ration par 25% tak ki chhoot.",
                from = businessSender("DMZIPB", SenderType.PROMOTIONAL),
            )
            message(
                17,
                ExpectedCategory.PEOPLE,
                "Ghar baithe loan lo, koi kagaz nahi. Abhi call karo ${phoneSender(n = 104)}",
                Expected(mayBeSpam = true),
                from = phoneSender(n = 103),
            )
            message(
                9,
                ExpectedCategory.OFFERS,
                "PennyPouch se recharge karo aur Rs 50 cashback pao.",
                Expected(amountPaise = paise("50")),
                from = businessSender("DMPPCH", SenderType.SERVICE),
            )
        } +
        family("offer-promo-hi", Language.HINDI, businessSender("000123", SenderType.PROMOTIONAL)) {
            message(
                10,
                ExpectedCategory.OFFERS,
                "त्योहार सेल: सभी कपड़ों पर 50% तक की छूट।",
            )
            message(
                11,
                ExpectedCategory.OFFERS,
                "मेडिनेस्ट: दवाइयों पर ₹100 की बचत, इस हफ्ते तक।",
                Expected(amountPaise = paise("100")),
                from = businessSender("DMMEDI", SenderType.PROMOTIONAL),
            )
            message(
                18,
                ExpectedCategory.PEOPLE,
                "घर बैठे रोज़ कमाएँ ₹5,000। आज ही इस लिंक पर जुड़ें: http://kamai-offer.example/j",
                Expected(
                    amountPaise = paise("5000"),
                    mayBeSpam = true,
                    suspicious = true,
                    warnings = setOf(Warning.SUSPICIOUS_LINK),
                ),
                from = phoneSender(n = 105),
            )
            message(
                13,
                ExpectedCategory.OFFERS,
                "फ़र्नलाइन के नए प्लान पर पहला महीना मुफ़्त।",
                from = businessSender("DMFIBR", SenderType.PROMOTIONAL),
            )
        }
