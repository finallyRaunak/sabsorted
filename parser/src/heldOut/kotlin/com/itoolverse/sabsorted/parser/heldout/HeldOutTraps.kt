// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.corpus.BankAlert
import com.itoolverse.sabsorted.parser.fixtures.corpus.Draft
import com.itoolverse.sabsorted.parser.fixtures.corpus.Expected
import com.itoolverse.sabsorted.parser.fixtures.corpus.ExpectedCategory
import com.itoolverse.sabsorted.parser.fixtures.corpus.Language
import com.itoolverse.sabsorted.parser.fixtures.corpus.family
import com.itoolverse.sabsorted.parser.fixtures.corpus.on
import com.itoolverse.sabsorted.parser.fixtures.corpus.paise

/** Held-out messages that are easy to take for something else. */
val heldOutTraps: List<Draft> =
    family("trap-money-mixed", Language.ENGLISH, businessSender("DMHARB", SenderType.SERVICE)) {
        message(
            42,
            ExpectedCategory.MONEY,
            "Dear customer, a/c **7152 debited for Rs 4,999.00 on 14-11-26. To dispute, SMS BLOCK" +
                " 7152 to 51888. Bank staff never ask for OTP. -Harbourlight",
            Expected(amountPaise = paise("4999.00"), transactionDate = on("2026-11-14")),
            alert = BankAlert.DEBIT,
        )
        message(
            43,
            ExpectedCategory.MONEY,
            "Rs 349.00 spent at Sale Point Demo using Velvetoak card XX2873 on 15-Nov-26.",
            Expected(amountPaise = paise("349.00"), payee = "Sale Point Demo", transactionDate = on("2026-11-15")),
            from = businessSender("DMVOAK", SenderType.SERVICE),
            alert = BankAlert.CARD_SPEND,
        )
    } +
        family("trap-office-mixed", Language.ENGLISH, "51888") {
            message(
                12,
                ExpectedCategory.GENERAL,
                "Congratulations, your job offer from Nila Travels is ready. HR will email the" +
                    " joining papers this week.",
            )
            message(
                13,
                ExpectedCategory.GENERAL,
                "Sale deed registration slot: Tuesday 10:30 at the sub-registrar desk. Carry" +
                    " originals.",
                from = businessSender("DMSEVA", SenderType.SERVICE),
            )
        } +
        family("trap-code-mixed", Language.ENGLISH, businessSender("DMPPCH", SenderType.TRANSACTIONAL)) {
            message(
                14,
                ExpectedCategory.OTP,
                "Your purchase of Rs 8,420.00 at Daily Deal Stores Demo on Harbourlight card **3348" +
                    " is waiting for approval. Complete it with OTP 551906",
                Expected(codes = listOf("551906"), amountPaise = paise("8420.00"), payee = "Daily Deal Stores Demo"),
                from = businessSender("DMHARB", SenderType.TRANSACTIONAL),
            )
            message(
                15,
                ExpectedCategory.OTP,
                "PennyPouch verification code: 7QX4M2. It expires in 5 minutes.",
                Expected(codes = listOf("7QX4M2"), validMinutes = 5),
            )
            message(
                16,
                ExpectedCategory.OTP,
                "350217 is your ZippyBasket login code.",
                Expected(codes = listOf("350217")),
                from = businessSender("DMZIPB", SenderType.TRANSACTIONAL),
            )
            message(
                17,
                ExpectedCategory.OTP,
                "Welcome to CineNook. Your PIN is 9902; you will need it at the kiosk.",
                Expected(codes = listOf("9902")),
                from = businessSender("DMCINE", SenderType.SERVICE),
            )
            message(
                18,
                ExpectedCategory.OTP,
                "Use 61530 to verify your email on MediNest.",
                Expected(codes = listOf("61530")),
                from = businessSender("DMMEDI", SenderType.TRANSACTIONAL),
            )
            message(
                19,
                ExpectedCategory.OTP,
                "ParcelPigeon: locker pickup code 8063 for parcel PP-330019.",
                Expected(codes = listOf("8063")),
                from = businessSender("DMPIGN", SenderType.SERVICE),
            )
            message(
                20,
                ExpectedCategory.OTP,
                "P-771204 is the OTP from Voxwave to move your number.",
                Expected(codes = listOf("771204")),
                from = businessSender("DMVOXW", SenderType.TRANSACTIONAL),
            )
        } +
        family("trap-offer-en", Language.ENGLISH, businessSender("DMGASS", SenderType.PROMOTIONAL)) {
            message(
                10,
                ExpectedCategory.OFFERS,
                "Cloudflame: 15% off on stove servicing this month. Book in the app.",
            )
        } +
        family("deal-weekend-hl", Language.HINGLISH, businessSender("DMMNCH", SenderType.PROMOTIONAL)) {
            message(
                11,
                ExpectedCategory.OFFERS,
                "Weekend offer! Har MunchMitra order par Rs 75 ki bachat.",
                Expected(amountPaise = paise("75")),
            )
        } +
        family("deal-weekend-hi", Language.HINDI, businessSender("DMMEDI", SenderType.PROMOTIONAL)) {
            message(
                12,
                ExpectedCategory.OFFERS,
                "मेडिनेस्ट सेल: जाँच पैकेज पर ₹250 की छूट।",
                Expected(amountPaise = paise("250")),
            )
        }
