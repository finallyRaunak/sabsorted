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
            ExpectedCategory.OTP,
            "Boarding Skylark? Quote secret number 66302 at the counter.",
            Expected(codes = listOf("66302")),
        )
        message(
            ExpectedCategory.OTP,
            "Two keys for your gas visit: 1845 to let the engineer in, 7093 to close the job." +
                " Cloudflame",
            Expected(codes = listOf("1845", "7093")),
            from = businessSender("DMGASS", SenderType.SERVICE),
        )
        message(
            ExpectedCategory.OTP,
            "Never forward this. 40817263 unlocks a 25,000 rupee transfer from PennyPouch.",
            Expected(codes = listOf("40817263"), amountPaise = paise("25000")),
            from = businessSender("DMPPCH", SenderType.TRANSACTIONAL),
        )
    } +
        family("otp-gate-hl", Language.HINGLISH, businessSender("DMCINE", SenderType.TRANSACTIONAL)) {
            message(
                ExpectedCategory.OTP,
                "Seat pakki karne wala number: 5521. Do minute me daal dijiye.",
                Expected(codes = listOf("5521")),
            )
            message(
                ExpectedCategory.OTP,
                "Ghar par saamaan lete waqt 2086 bol dena, tabhi delivery poori hogi.",
                Expected(codes = listOf("2086")),
                from = businessSender("DMZIPB", SenderType.SERVICE),
            )
            message(
                ExpectedCategory.OTP,
                "Aapka passcode bina space ke likhein: 740259. Yeh ek hi baar chalega.",
                Expected(codes = listOf("740259")),
                from = "DEMOINFO",
            )
        } +
        family("otp-gate-hi", Language.HINDI, businessSender("DMSEVA", SenderType.GOVERNMENT)) {
            message(
                ExpectedCategory.OTP,
                "पहचान पुष्टि संख्या ३९१५०८ है, पोर्टल पर भरें।",
                Expected(codes = listOf("391508")),
            )
            message(
                ExpectedCategory.OTP,
                "दवा की डिलीवरी के समय अंक 4263 दिखाएँ।",
                Expected(codes = listOf("4263")),
                from = businessSender("DMMEDI", SenderType.SERVICE),
            )
            message(
                ExpectedCategory.OTP,
                "कूपन नहीं, लॉगिन अंक है: 9174।",
                Expected(codes = listOf("9174")),
                from = businessSender("DMMNCH", SenderType.TRANSACTIONAL),
            )
        }
