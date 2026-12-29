// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender

/** Messages that are easy to take for something else. */
val practiceTraps: List<Draft> =
    family("trap-money-en", Language.ENGLISH, businessSender("DMQUIL", SenderType.SERVICE)) {
        message(
            71,
            ExpectedCategory.MONEY,
            "Rs.1,499.00 spent on Quillstone Card XX1190 at Big Sale Mart Demo on 18-11-26. Avl" +
                " limit Rs.45,202.00.",
            Expected(amountPaise = paise("1499.00"), payee = "Big Sale Mart Demo", transactionDate = on("2026-11-18")),
            alert = BankAlert.CARD_SPEND,
        )
        message(
            72,
            ExpectedCategory.MONEY,
            "INR 860.00 debited from A/c XX7730 towards Deal Corner Demo on 19NOV26. -Copperkite",
            Expected(amountPaise = paise("860.00"), payee = "Deal Corner Demo", transactionDate = on("2026-11-19")),
            from = businessSender("DMKITE", SenderType.SERVICE),
            alert = BankAlert.DEBIT,
        )
        message(
            73,
            ExpectedCategory.MONEY,
            "Rs 3,100.00 debited from A/c XX4821 on 21-11-26. Not done by you? SMS BLOCK 4821 to" +
                " 50999 at once. Never share your OTP with anyone. -Quillstone Bank",
            Expected(amountPaise = paise("3100.00"), transactionDate = on("2026-11-21")),
            alert = BankAlert.DEBIT,
        )
    } +
        family("trap-office-en", Language.ENGLISH, "DEMOINFO") {
            message(
                16,
                ExpectedCategory.GENERAL,
                "We are glad to offer you the post of store assistant. Your offer letter is in your" +
                    " email. Please reply by 25 Nov.",
            )
            message(
                17,
                ExpectedCategory.GENERAL,
                "Demo Seva Kendra: the sale deed for plot 14 is ready to sign. Bring two witnesses on" +
                    " Monday at 11.",
                from = businessSender("DMSEVA", SenderType.SERVICE),
            )
        } +
        family("trap-code-en", Language.ENGLISH, businessSender("DMPPCH", SenderType.TRANSACTIONAL)) {
            message(
                22,
                ExpectedCategory.OTP,
                "Payment request of Rs.7,250.00 to Harit Nursery from A/c XX4821 through net banking" +
                    " on 20-11-26. To authorise it, enter the one time password 390174",
                Expected(
                    codes = listOf("390174"),
                    amountPaise = paise("7250.00"),
                    payee = "Harit Nursery",
                    transactionDate = on("2026-11-20"),
                ),
                from = businessSender("DMQUIL", SenderType.TRANSACTIONAL),
            )
            message(
                23,
                ExpectedCategory.OTP,
                "Your OTP for PennyPouch is K7P42Q. Valid for 10 minutes.",
                Expected(codes = listOf("K7P42Q"), validMinutes = 10),
            )
            message(
                24,
                ExpectedCategory.OTP,
                "6638 is your CineNook verification code.",
                Expected(codes = listOf("6638")),
                from = businessSender("DMCINE", SenderType.TRANSACTIONAL),
            )
            message(
                25,
                ExpectedCategory.OTP,
                "Your PIN is 5207. Change it after your first login. -MediNest",
                Expected(codes = listOf("5207")),
                from = businessSender("DMMEDI", SenderType.SERVICE),
            )
            message(
                26,
                ExpectedCategory.OTP,
                "Use 8841 to verify your mobile number on ZippyBasket.",
                Expected(codes = listOf("8841")),
                from = businessSender("DMZIPB", SenderType.TRANSACTIONAL),
            )
            message(
                27,
                ExpectedCategory.OTP,
                "Pickup code 2759: show it at the ParcelPigeon counter.",
                Expected(codes = listOf("2759")),
                from = businessSender("DMPIGN", SenderType.SERVICE),
            )
            message(
                28,
                ExpectedCategory.OTP,
                "G-503918 is your code to sign in to the demo shop.",
                Expected(codes = listOf("503918")),
                from = "DemoShop",
            )
        } +
        family("trap-code-hi", Language.HINDI, businessSender("DMTHRD", SenderType.TRANSACTIONAL)) {
            message(
                29,
                ExpectedCategory.OTP,
                "आपका कोड 264905 है।",
                Expected(codes = listOf("264905")),
            )
        } +
        family("trap-offer-hl", Language.HINGLISH, businessSender("DMMNCH", SenderType.PROMOTIONAL)) {
            message(
                14,
                ExpectedCategory.OFFERS,
                "MunchMitra par aaj lunch combo par Rs 60 off. Abhi order karein.",
                Expected(amountPaise = paise("60")),
            )
        } +
        family("trap-offer-hi", Language.HINDI, businessSender("DMTHRD", SenderType.PROMOTIONAL)) {
            message(
                15,
                ExpectedCategory.OFFERS,
                "थ्रेडलूम: सर्दी के कपड़ों पर खास छूट, सिर्फ़ इस रविवार।",
            )
        }
