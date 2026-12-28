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

/** Held-out bills, recharges and wallet payments. */
val heldOutMoney: List<Draft> =
    family("utility-gas-en", Language.ENGLISH, businessSender("DMGASS", SenderType.SERVICE)) {
        message(
            ExpectedCategory.MONEY,
            "Cloudflame has raised your cylinder invoice: 1,103 rupees, kindly clear it by" +
                " 29/11/2026.",
            Expected(amountPaise = paise("1103"), dueDate = on("2026-11-29")),
        )
        message(
            ExpectedCategory.MONEY,
            "We got your 799 rupees for Fernline, receipt FL-55. Thank you.",
            Expected(amountPaise = paise("799")),
            from = businessSender("DMFIBR", SenderType.TRANSACTIONAL),
        )
        message(
            ExpectedCategory.MONEY,
            "Top-up of 200 rupees added to PennyPouch.",
            Expected(amountPaise = paise("200")),
            from = businessSender("DMPPCH", SenderType.TRANSACTIONAL),
        )
    } +
        family("utility-mobile-hl", Language.HINGLISH, businessSender("DMVOXW", SenderType.TRANSACTIONAL)) {
            message(
                ExpectedCategory.MONEY,
                "Recharge safal! 479 rupaye wala pack chalu ho gaya.",
                Expected(amountPaise = paise("479")),
            )
            message(
                ExpectedCategory.MONEY,
                "Bijli ka hisaab taiyar: 964 rupaye, 1 Dec 2026 aakhri din.",
                Expected(amountPaise = paise("964"), dueDate = on("2026-12-01")),
                from = businessSender("DMGRID", SenderType.TRANSACTIONAL),
            )
            message(
                ExpectedCategory.MONEY,
                "Gas booking ka paisa 1,050 rupaye mil gaya, dhanyavaad.",
                Expected(amountPaise = paise("1050")),
                from = businessSender("DMGASS", SenderType.TRANSACTIONAL),
            )
        } +
        family("utility-gas-hi", Language.HINDI, businessSender("DMGASS", type = null)) {
            message(
                ExpectedCategory.MONEY,
                "गैस सिलेंडर की राशि 903 रुपये 30-11-2026 तक चुकाएँ।",
                Expected(amountPaise = paise("903"), dueDate = on("2026-11-30")),
            )
            message(
                ExpectedCategory.MONEY,
                "फ़र्नलाइन ब्रॉडबैंड शुल्क 599 रुपये प्राप्त हुआ।",
                Expected(amountPaise = paise("599")),
                from = businessSender("DMFIBR", SenderType.TRANSACTIONAL),
            )
            message(
                ExpectedCategory.MONEY,
                "आपका वॉक्सवेव बैलेंस ख़त्म होने को है, 155 रुपये का रिचार्ज कराएँ।",
                Expected(amountPaise = paise("155")),
                from = businessSender("DMVOXW", SenderType.SERVICE),
            )
        }
