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
            1,
            ExpectedCategory.ORDERS,
            "Delivered: package 902614 was handed over at 4:10 pm. -ParcelPigeon",
        )
        message(
            2,
            ExpectedCategory.ORDERS,
            "Delivery attempt failed for your shipment. We will try again tomorrow. Get 5%" +
                " cashback on prepaid orders.",
        )
        message(
            3,
            ExpectedCategory.ORDERS,
            "Refund initiated: Rs 1,349 for your returned kettle will be credited to the source" +
                " account in 3-5 days.",
            Expected(amountPaise = paise("1349")),
            from = businessSender("DMZIPB", SenderType.TRANSACTIONAL),
        )
        message(
            4,
            ExpectedCategory.ORDERS,
            "Rs 1,349 refund credited to your A/c on 20-11-26 against the returned kettle." +
                " -ZippyBasket",
            Expected(amountPaise = paise("1349"), transactionDate = on("2026-11-20")),
            from = businessSender("DMZIPB", SenderType.TRANSACTIONAL),
        )
    } +
        family("journey-hl", Language.HINGLISH, phoneSender(n = 201)) {
            message(
                5,
                ExpectedCategory.ORDERS,
                "Bus ticket confirm hai: seat 7, 8 | Test Pur se Demo Ghat | 5:30 AM | Rs 900 ka payment ho gaya.",
                Expected(amountPaise = paise("900")),
            )
            message(
                6,
                ExpectedCategory.ORDERS,
                "Order dispatch ho gaya hai, parso tak deliver hoga. -Threadloom",
                from = businessSender("DMTHRD", SenderType.SERVICE),
            )
            message(
                7,
                ExpectedCategory.ORDERS,
                "PNR RL55302 confirm ho gaya hai: train 09998, coach S4 berth 12.",
                from = businessSender("DMSKYL", SenderType.TRANSACTIONAL),
            )
        } +
        family("journey-hi", Language.HINDI, businessSender("DMMEDI", SenderType.SERVICE)) {
            message(
                8,
                ExpectedCategory.ORDERS,
                "आपका ऑर्डर 773140 डिलीवर हो गया है।",
            )
            message(
                9,
                ExpectedCategory.ORDERS,
                "रिफंड शुरू: लौटाए गए सामान के ₹420 3 से 5 दिन में आपके खाते में आएँगे।",
                Expected(amountPaise = paise("420")),
            )
            message(
                10,
                ExpectedCategory.ORDERS,
                "₹420 का रिफंड आपके खाते में जमा हो गया है।",
                Expected(amountPaise = paise("420")),
                from = businessSender("DMMEDI", SenderType.TRANSACTIONAL),
            )
        }
