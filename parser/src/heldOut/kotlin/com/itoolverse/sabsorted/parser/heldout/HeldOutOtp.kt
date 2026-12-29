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
import com.itoolverse.sabsorted.parser.fixtures.corpus.paise

/** Held-out one-time codes outside the bank families. */
val heldOutOtp: List<Draft> =
    family("otp-gate-en", Language.ENGLISH, businessSender("DMSKYL", SenderType.TRANSACTIONAL)) {
        message(
            5,
            ExpectedCategory.OTP,
            "Use OTP 66302 to check in at the Skylark counter.",
            Expected(codes = listOf("66302")),
        )
        message(
            6,
            ExpectedCategory.OTP,
            "Cloudflame visit: start OTP 1845, completion OTP 7093. Share only with the engineer" +
                " at your door.",
            Expected(codes = listOf("1845", "7093")),
            from = businessSender("DMGASS", SenderType.SERVICE),
        )
        message(
            7,
            ExpectedCategory.OTP,
            "40817263 is the one time password for transferring Rs 25,000 from your PennyPouch" +
                " wallet. Never share it.",
            Expected(codes = listOf("40817263"), amountPaise = paise("25000")),
            from = businessSender("DMPPCH", SenderType.TRANSACTIONAL),
        )
    } +
        family("otp-gate-hl", Language.HINGLISH, businessSender("DMCINE", SenderType.TRANSACTIONAL)) {
            message(
                8,
                ExpectedCategory.OTP,
                "CineNook OTP: 5521. 2 minute me expire ho jayega.",
                Expected(codes = listOf("5521"), validMinutes = 2),
            )
            message(
                9,
                ExpectedCategory.OTP,
                "Delivery OTP 2086 hai. Saamaan milne par hi delivery boy ko batayein. -ZippyBasket",
                Expected(codes = listOf("2086")),
                from = businessSender("DMZIPB", SenderType.SERVICE),
            )
            message(
                10,
                ExpectedCategory.OTP,
                "Aapka login passcode 740259 hai.",
                Expected(codes = listOf("740259")),
                from = "DEMOINFO",
            )
        } +
        family("otp-gate-hi", Language.HINDI, businessSender("DMSEVA", SenderType.GOVERNMENT)) {
            message(
                11,
                ExpectedCategory.OTP,
                "पोर्टल पर पहचान पुष्टि के लिए ओटीपी ३९१५०८ भरें।",
                Expected(codes = listOf("391508")),
            )
            message(
                12,
                ExpectedCategory.OTP,
                "दवा लेते समय डिलीवरी कोड 4263 बताएँ।",
                Expected(codes = listOf("4263")),
                from = businessSender("DMMEDI", SenderType.SERVICE),
            )
            message(
                13,
                ExpectedCategory.OTP,
                "MunchMitra ऐप में जाने का कोड 9174 है।",
                Expected(codes = listOf("9174")),
                from = businessSender("DMMNCH", SenderType.TRANSACTIONAL),
            )
        }
