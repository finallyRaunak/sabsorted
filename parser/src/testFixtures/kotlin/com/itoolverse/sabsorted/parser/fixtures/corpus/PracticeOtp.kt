// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender

/** One-time codes of the practice set, outside the bank families. */
val practiceOtp: List<Draft> =
    family("otp-login-en", Language.ENGLISH, businessSender("DMZIPB", SenderType.TRANSACTIONAL)) {
        message(
            9,
            ExpectedCategory.OTP,
            "Your ZippyBasket sign-in code is 5092.",
            Expected(codes = listOf("5092")),
        )
        message(
            10,
            ExpectedCategory.OTP,
            "Share PIN 8146 with the ParcelPigeon rider only after you get parcel PP-204471.",
            Expected(codes = listOf("8146")),
            from = businessSender("DMPIGN", SenderType.SERVICE),
        )
        message(
            11,
            ExpectedCategory.OTP,
            "CineNook: start code 3318 opens your booking, gate code 9024 opens the parking. Both" +
                " end tonight.",
            Expected(codes = listOf("3318", "9024")),
            from = businessSender("DMCINE", SenderType.SERVICE),
        )
        message(
            12,
            ExpectedCategory.OTP,
            "719004 is your one-time code for MediNest. Order 558213 stays on hold until you" +
                " enter it.",
            Expected(codes = listOf("719004")),
            from = businessSender("DMMEDI", SenderType.SERVICE),
        )
        message(
            13,
            ExpectedCategory.OTP,
            "Demo code: 2467. Enter it to confirm your number.",
            Expected(codes = listOf("2467")),
            from = "DemoShop",
        )
    } +
        family("otp-app-hl", Language.HINGLISH, businessSender("DMMNCH", SenderType.TRANSACTIONAL)) {
            message(
                14,
                ExpectedCategory.OTP,
                "MunchMitra login ke liye aapka code 4471 hai, 5 minute tak chalega.",
                Expected(codes = listOf("4471"), validMinutes = 5),
            )
            message(
                15,
                ExpectedCategory.OTP,
                "Delivery ke samay rider ko OTP 9635 batayein. ParcelPigeon",
                Expected(codes = listOf("9635")),
                from = businessSender("DMPIGN", SenderType.SERVICE),
            )
            message(
                16,
                ExpectedCategory.OTP,
                "Aapka PennyPouch OTP 120984 hai. Rs 2,000 wallet me jodne ke liye use karein.",
                Expected(codes = listOf("120984"), amountPaise = paise("2000")),
                from = businessSender("DMPPCH", SenderType.TRANSACTIONAL),
            )
            message(
                17,
                ExpectedCategory.OTP,
                "Demo Seva Kendra portal ke liye aapka OTP 556201 hai.",
                Expected(codes = listOf("556201")),
                from = businessSender("DMSEVA", SenderType.GOVERNMENT),
            )
        } +
        family("otp-app-hi", Language.HINDI, businessSender("DMMEDI", SenderType.TRANSACTIONAL)) {
            message(
                18,
                ExpectedCategory.OTP,
                "मेडिनेस्ट में प्रवेश के लिए आपका कोड ६०४२८१ है।",
                Expected(codes = listOf("604281")),
            )
            message(
                19,
                ExpectedCategory.OTP,
                "थ्रेडलूम: खाता बनाने के लिए ओटीपी 3057 डालें।",
                Expected(codes = listOf("3057")),
                from = businessSender("DMTHRD", SenderType.TRANSACTIONAL),
            )
            message(
                20,
                ExpectedCategory.OTP,
                "पार्सल लेते समय कोड 7712 बताएं। पार्सलपिजन",
                Expected(codes = listOf("7712")),
                from = businessSender("DMPIGN", SenderType.SERVICE),
            )
            message(
                21,
                ExpectedCategory.OTP,
                "आपका सत्यापन कोड 884120 है। यह 10 मिनट तक मान्य है।",
                Expected(codes = listOf("884120"), validMinutes = 10),
                from = "50999",
            )
        }
