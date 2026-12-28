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

/** Held-out orders, refunds and journeys. */
val heldOutOrders: List<Draft> =
    family("journey-en", Language.ENGLISH, businessSender("DMPIGN", SenderType.SERVICE)) {
        message(
            ExpectedCategory.ORDERS,
            "Your ParcelPigeon consignment 902614 has crossed the city hub.",
        )
        message(
            ExpectedCategory.ORDERS,
            "Sorry we missed you. We will try your door again tomorrow. Tip: prepaid orders get" +
                " 5% back next week!",
        )
        message(
            ExpectedCategory.ORDERS,
            "Money for your returned kettle, 1,349 rupees, is on its way back to you.",
            Expected(amountPaise = paise("1349")),
            from = businessSender("DMZIPB", SenderType.TRANSACTIONAL),
        )
        message(
            ExpectedCategory.ORDERS,
            "All done: the 1,349 rupees for the returned kettle reached your account on 20" +
                " November 2026.",
            Expected(amountPaise = paise("1349"), transactionDate = on("2026-11-20")),
            from = businessSender("DMZIPB", SenderType.TRANSACTIONAL),
        )
    } +
        family("journey-hl", Language.HINGLISH, phoneSender(n = 201)) {
            message(
                ExpectedCategory.ORDERS,
                "Bus confirm hai ji. Seat 7 aur 8, Test Pur se Demo Ghat, subah 5:30 nikalegi. 900" +
                    " rupaye mil gaye.",
                Expected(amountPaise = paise("900")),
            )
            message(
                ExpectedCategory.ORDERS,
                "Samaan godown se nikal chuka hai, parso tak darwaze par.",
                from = businessSender("DMTHRD", SenderType.SERVICE),
            )
            message(
                ExpectedCategory.ORDERS,
                "Gaadi 09998 ka PNR RL55302 pakka hua, dabba S4, berth 12.",
                from = businessSender("DMSKYL", SenderType.TRANSACTIONAL),
            )
        } +
        family("journey-hi", Language.HINDI, businessSender("DMMEDI", SenderType.SERVICE)) {
            message(
                ExpectedCategory.ORDERS,
                "दवाइयों की खेप 773140 रवाना हो चुकी है।",
            )
            message(
                ExpectedCategory.ORDERS,
                "वापसी स्वीकार हुई। 420 रुपये लौटाने की प्रक्रिया जारी है।",
                Expected(amountPaise = paise("420")),
            )
            message(
                ExpectedCategory.ORDERS,
                "420 रुपये की वापसी आपके खाते तक पहुँच गई।",
                Expected(amountPaise = paise("420")),
                from = businessSender("DMMEDI", SenderType.TRANSACTIONAL),
            )
        }
