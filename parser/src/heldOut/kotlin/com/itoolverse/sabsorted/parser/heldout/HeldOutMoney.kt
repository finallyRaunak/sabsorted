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
            33,
            ExpectedCategory.MONEY,
            "Gas bill of Rs 1,103 is due on 29/11/2026. Consumer 77-2201. Pay on the Cloudflame" +
                " app.",
            Expected(amountPaise = paise("1103"), dueDate = on("2026-11-29")),
        )
        message(
            34,
            ExpectedCategory.MONEY,
            "Payment of Rs 799 received towards your Fernline bill. Receipt FL-55.",
            Expected(amountPaise = paise("799")),
            from = businessSender("DMFIBR", SenderType.TRANSACTIONAL),
        )
        message(
            35,
            ExpectedCategory.MONEY,
            "Rs 200 added to your PennyPouch wallet.",
            Expected(amountPaise = paise("200")),
            from = businessSender("DMPPCH", SenderType.TRANSACTIONAL),
        )
    } +
        family("utility-mobile-hl", Language.HINGLISH, businessSender("DMVOXW", SenderType.TRANSACTIONAL)) {
            message(
                36,
                ExpectedCategory.MONEY,
                "Recharge successful: Rs 479 ka pack aapke Voxwave number par active hai.",
                Expected(amountPaise = paise("479")),
            )
            message(
                37,
                ExpectedCategory.MONEY,
                "Electricity bill Rs 964, due date 01/12/26. Late fee se bachein. -BrightGrid",
                Expected(amountPaise = paise("964"), dueDate = on("2026-12-01")),
                from = businessSender("DMGRID", SenderType.TRANSACTIONAL),
            )
            message(
                38,
                ExpectedCategory.MONEY,
                "Gas booking ke liye Rs 1,050 ka payment mil gaya hai.",
                Expected(amountPaise = paise("1050")),
                from = businessSender("DMGASS", SenderType.TRANSACTIONAL),
            )
        } +
        family("utility-gas-hi", Language.HINDI, businessSender("DMGASS", type = null)) {
            message(
                39,
                ExpectedCategory.MONEY,
                "गैस बिल ₹903 देय है। अंतिम तारीख 30-11-2026।",
                Expected(amountPaise = paise("903"), dueDate = on("2026-11-30")),
            )
            message(
                40,
                ExpectedCategory.MONEY,
                "आपके फ़र्नलाइन बिल के ₹599 प्राप्त हुए।",
                Expected(amountPaise = paise("599")),
                from = businessSender("DMFIBR", SenderType.TRANSACTIONAL),
            )
            message(
                41,
                ExpectedCategory.MONEY,
                "वॉक्सवेव: आपका प्लान समाप्त होने वाला है। ₹155 का रिचार्ज करें।",
                Expected(amountPaise = paise("155")),
                from = businessSender("DMVOXW", SenderType.SERVICE),
            )
        }
