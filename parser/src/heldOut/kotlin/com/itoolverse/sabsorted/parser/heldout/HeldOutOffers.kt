// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.corpus.Draft
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.corpus.family
import com.itoolverse.sabsorted.parser.fixtures.corpus.on
import com.itoolverse.sabsorted.parser.fixtures.corpus.paise
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Held-out promotions. */
val heldOutOffers: List<Draft> =
    family("deal-en", Language.ENGLISH, businessSender("DMCINE", SenderType.PROMOTIONAL)) {
        message(
            1,
            ExpectedCategory.OFFERS,
            "Popcorn is on the house every Tuesday this month. Unsubscribe:" +
                " https://cinenook.example/no",
        )
        message(
            2,
            ExpectedCategory.OFFERS,
            "Upgrade your Fernline speed, extra 199 rupees a month, first fortnight gratis.",
            Expected(amountPaise = paise("199")),
            from = businessSender("DMFIBR", SenderType.SERVICE),
        )
        message(
            12,
            ExpectedCategory.PEOPLE,
            "CONGRATS! Your mobile has won a 7 lakh lucky draw. Claim at" +
                " http://lucky-claim.example/w",
            Expected(amountPaise = paise("700000"), mayBeSpam = true, suspicious = true),
            from = phoneSender(n = 202),
        )
    } +
        family("deal-hl", Language.HINGLISH, businessSender("000123", SenderType.PROMOTIONAL)) {
            message(
                4,
                ExpectedCategory.OFFERS,
                "Mausam suhana, daam diwana! Jute chappal aadhe daam par, sirf is weekend.",
            )
            message(
                13,
                ExpectedCategory.PEOPLE,
                "Share market tips free, roz 3000 kamao. Group join karo abhi.",
                Expected(amountPaise = paise("3000"), mayBeSpam = true),
                from = phoneSender(n = 203),
            )
            message(
                6,
                ExpectedCategory.OFFERS,
                "Voxwave family pack lo aur teen number ek bill me jodo. Pehla mahina muft.",
                from = businessSender("DMVOXW", SenderType.PROMOTIONAL),
            )
        } +
        family("deal-hi", Language.HINDI, businessSender("DMZIPB", SenderType.PROMOTIONAL)) {
            message(
                7,
                ExpectedCategory.OFFERS,
                "रसोई का सामान सस्ते में! आज रात तक खास दाम।",
            )
            message(
                8,
                ExpectedCategory.OFFERS,
                "नए खुले नर्सरी में पौधों पर 2 के साथ 1 मुफ़्त।",
                from = businessSender("009876", SenderType.PROMOTIONAL),
            )
            message(
                14,
                ExpectedCategory.PEOPLE,
                "बिना गारंटी 3 लाख तक का कर्ज़, आज ही फ़ोन करें ${phoneSender(n = 205)}",
                Expected(amountPaise = paise("300000"), mayBeSpam = true),
                from = phoneSender(n = 204),
            )
        }
