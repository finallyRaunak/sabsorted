// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender

/** Bills, recharges and wallet payments of the practice set. */
val practiceMoney: List<Draft> =
    family("money-misc-en", Language.ENGLISH, businessSender("DMGRID", SenderType.SERVICE)) {
        message(
            65,
            ExpectedCategory.MONEY,
            "BrightGrid Power: bill for consumer no. 44-0917 is Rs 1,736. Due date 24-11-2026." +
                " Pay at https://pay.brightgrid.example",
            Expected(amountPaise = paise("1736"), dueDate = on("2026-11-24")),
        )
        message(
            66,
            ExpectedCategory.MONEY,
            "Your PennyPouch wallet was charged Rs 89 for MunchMitra on 09-11-2026.",
            Expected(amountPaise = paise("89"), payee = "MunchMitra", transactionDate = on("2026-11-09")),
            from = businessSender("DMPPCH", SenderType.TRANSACTIONAL),
        )
    } +
        family("money-misc-hl", Language.HINGLISH, businessSender("DMVOXW", SenderType.SERVICE)) {
            message(
                67,
                ExpectedCategory.MONEY,
                "Aapka Voxwave plan 2 din me khatam hoga. Seva chalu rakhne ke liye Rs 299 ka" +
                    " recharge karein.",
                Expected(amountPaise = paise("299")),
            )
            message(
                68,
                ExpectedCategory.MONEY,
                "Voxwave postpaid bill Rs 588 ban gaya hai, 26-11-2026 se pehle bhar dijiye.",
                Expected(amountPaise = paise("588"), dueDate = on("2026-11-26")),
            )
        } +
        family("money-misc-hi", Language.HINDI, businessSender("DMGRID", type = null)) {
            message(
                69,
                ExpectedCategory.MONEY,
                "ब्राइटग्रिड: आपका बिजली बिल ₹2,310 है। भुगतान की अंतिम तारीख 28-11-2026 है।",
                Expected(amountPaise = paise("2310"), dueDate = on("2026-11-28")),
            )
            message(
                70,
                ExpectedCategory.MONEY,
                "वॉक्सवेव: आपका प्रीपेड प्लान कल समाप्त होगा। ₹239 से रिचार्ज करें।",
                Expected(amountPaise = paise("239"), dueDate = on("2026-11-11")),
                from = businessSender("DMVOXW", SenderType.SERVICE),
            )
        }
