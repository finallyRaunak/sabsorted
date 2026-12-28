// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Orders, refunds, bookings and trips of the practice set. */
val practiceOrders: List<Draft> =
    family("order-shop-en", Language.ENGLISH, businessSender("DMZIPB", SenderType.SERVICE)) {
        message(
            1,
            ExpectedCategory.ORDERS,
            "ZippyBasket: order 730518 is packed and will reach you on 13 Nov.",
        )
        message(
            2,
            ExpectedCategory.ORDERS,
            "Delivered! Parcel PP-881204 was left with your neighbour. Rate us, and get 10% off" +
                " your next order with code NEXT10.",
            from = businessSender("DMPIGN", SenderType.SERVICE),
        )
        message(
            3,
            ExpectedCategory.ORDERS,
            "Refund of Rs 649 for order 730518 has been started. It takes 5 to 7 working days.",
            Expected(amountPaise = paise("649")),
        )
        message(
            4,
            ExpectedCategory.ORDERS,
            "Your refund of Rs 649 for order 730518 is complete and was sent to your bank on" +
                " 17-11-2026.",
            Expected(amountPaise = paise("649"), transactionDate = on("2026-11-17")),
        )
        message(
            5,
            ExpectedCategory.ORDERS,
            "Skylark Rail: PNR DX40817, train 09999, coach B2 seat 31, 22 Nov, departs 06:40.",
            from = businessSender("DMSKYL", SenderType.TRANSACTIONAL),
        )
    } +
        family("order-trip-hl", Language.HINGLISH, businessSender("DMSKYL", SenderType.SERVICE)) {
            message(
                6,
                ExpectedCategory.ORDERS,
                "Aapki Skylark Air flight DX-412 ab 18:25 par udegi. Booking SKY7Q2.",
            )
            message(
                7,
                ExpectedCategory.ORDERS,
                "Aapka MunchMitra order 204816 raaste me hai, 20 minute me pahunchega.",
                from = businessSender("DMMNCH", SenderType.SERVICE),
            )
            message(
                8,
                ExpectedCategory.ORDERS,
                "Order 661930 cancel ho gaya. Rs 1,120 ka refund shuru kar diya gaya hai.",
                Expected(amountPaise = paise("1120")),
                from = businessSender("DMTHRD", SenderType.SERVICE),
            )
            message(
                9,
                ExpectedCategory.ORDERS,
                "Nila Travels bus ticket: seat 14, Demo Nagar se Test Pur, 23/11, raat 9 baje. Boarding" +
                    " Gandhi Chowk. Kiraya Rs 450.",
                Expected(amountPaise = paise("450")),
                from = phoneSender(n = 101),
            )
            message(
                10,
                ExpectedCategory.ORDERS,
                "Rs 1,120 ka refund aapke khaate me bhej diya gaya hai, order 661930.",
                Expected(amountPaise = paise("1120")),
                from = businessSender("DMTHRD", SenderType.TRANSACTIONAL),
            )
        } +
        family("order-shop-hi", Language.HINDI, businessSender("DMTHRD", SenderType.SERVICE)) {
            message(
                11,
                ExpectedCategory.ORDERS,
                "थ्रेडलूम: आपका ऑर्डर 418206 भेज दिया गया है।",
            )
            message(
                12,
                ExpectedCategory.ORDERS,
                "आपका पार्सल आज शाम तक पहुँचेगा। पार्सलपिजन",
                from = businessSender("DMPIGN", SenderType.SERVICE),
            )
            message(
                13,
                ExpectedCategory.ORDERS,
                "ऑर्डर 418206 के लिए ₹899 का रिफंड शुरू हो गया है।",
                Expected(amountPaise = paise("899")),
            )
            message(
                14,
                ExpectedCategory.ORDERS,
                "ऑर्डर 418206 का ₹899 रिफंड पूरा हुआ।",
                Expected(amountPaise = paise("899")),
            )
            message(
                15,
                ExpectedCategory.ORDERS,
                "सिनेनुक: आपकी 2 टिकटें बुक हो गईं। शो 24 नवंबर, शाम 7 बजे।",
                from = businessSender("DMCINE", SenderType.TRANSACTIONAL),
            )
        }
