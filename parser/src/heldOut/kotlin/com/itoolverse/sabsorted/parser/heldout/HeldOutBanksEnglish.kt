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

/** Held-out banks that write in English. */
val heldOutBanksEnglish: List<Draft> =
    family("bank-harbourlight", Language.ENGLISH, businessSender("DMHARB", SenderType.TRANSACTIONAL, prefix = "AD")) {
        message(
            1,
            ExpectedCategory.MONEY,
            "A/c **7152 debited INR 1,765.40 on 02-11-26; Info: UPI/Demo Fuel Point. Avl Bal INR" +
                " 59,255.35. -Harbourlight",
            Expected(amountPaise = paise("1765.40"), payee = "Demo Fuel Point", transactionDate = on("2026-11-02")),
            alert = BankAlert.DEBIT,
        )
        message(
            2,
            ExpectedCategory.MONEY,
            "A/c **7152 is credited by INR 9,300.00 on 03-11-26 (IMPS from Joseph). Updated bal:" +
                " INR 68,555.35 -Harbourlight",
            Expected(amountPaise = paise("9300.00"), payee = "Joseph", transactionDate = on("2026-11-03")),
            alert = BankAlert.CREDIT,
        )
        message(
            3,
            ExpectedCategory.MONEY,
            "Alert! You've spent INR 412.00 on your Harbourlight Credit Card **3348 at Blue" +
                " Lantern Cafe on 04/11/2026. Available limit: INR 1,09,588.00",
            Expected(amountPaise = paise("412.00"), payee = "Blue Lantern Cafe", transactionDate = on("2026-11-04")),
            alert = BankAlert.CARD_SPEND,
        )
        message(
            4,
            ExpectedCategory.MONEY,
            "UPI txn successful: A/c **7152 to nila.travels@demobank, INR 2,75,000.00, 05-11-26," +
                " UPI Ref HL4471. Not you? Report it to the bank. -Harbourlight",
            Expected(
                amountPaise = paise("275000.00"),
                payee = "nila.travels@demobank",
                transactionDate = on("2026-11-05"),
            ),
            alert = BankAlert.UPI,
        )
        message(
            5,
            ExpectedCategory.MONEY,
            "INR 3,500.00 withdrawn from A/c **7152 at ATM HL-77 on 06-11-26 18:42. Avl Bal INR" +
                " 61,020.75. -Harbourlight",
            Expected(amountPaise = paise("3500.00"), transactionDate = on("2026-11-06")),
            arrival = on("2026-11-09"),
            alert = BankAlert.ATM,
        )
        message(
            6,
            ExpectedCategory.MONEY,
            "Avl Bal in your Harbourlight a/c **7152 as of 07-11-26 06:00 hrs: INR 61,020.75",
            Expected(amountPaise = paise("61020.75")),
            alert = BankAlert.BALANCE,
        )
        message(
            7,
            ExpectedCategory.MONEY,
            "Low balance alert! A/c **7152: INR 58.20. Maintain the minimum balance to avoid" +
                " penalty. -Harbourlight",
            Expected(amountPaise = paise("58.20")),
            alert = BankAlert.LOW_BALANCE,
        )
        message(
            8,
            ExpectedCategory.MONEY,
            "Your Harbourlight Credit Card **3348 bill is generated. Total amt due: INR" +
                " 4,02,118.00; Min due: INR 20,106.00; Due date: 03-12-26. Pay:" +
                " https://harbourlight.example/c",
            Expected(amountPaise = paise("402118.00"), dueDate = on("2026-12-03")),
            alert = BankAlert.BILL_DUE,
        )
        message(
            1,
            ExpectedCategory.OTP,
            "OTP for your Harbourlight login is 90215. Valid for 3 mins. Do not share it with" +
                " anyone.",
            Expected(codes = listOf("90215"), validMinutes = 3),
            alert = BankAlert.OTP,
        )
    } +
        family("bank-velvetoak", Language.ENGLISH, businessSender("DMVOAK", type = null, prefix = "TM")) {
            message(
                9,
                ExpectedCategory.MONEY,
                "VELVETOAK | Debit | A/C XX6641 | Rs 2,20,00,000.00 | 07-Nov-26 | RTGS to NILA" +
                    " TRAVELS",
                Expected(
                    amountPaise = paise("22000000.00"),
                    payee = "Nila Travels",
                    transactionDate = on("2026-11-07"),
                ),
                alert = BankAlert.DEBIT,
            )
            message(
                10,
                ExpectedCategory.MONEY,
                "VELVETOAK | Rs 7,45,000.00 credited | A/C XX6641 | 08-Nov-26 | NEFT from ASHA",
                Expected(amountPaise = paise("745000.00"), payee = "Asha", transactionDate = on("2026-11-08")),
                alert = BankAlert.CREDIT,
            )
            message(
                11,
                ExpectedCategory.MONEY,
                "VELVETOAK | Card XX2873 | Rs 980.00 spent | SHARMA MEDICALS DEMO | 09-Nov-26 | Not" +
                    " you? Call the number on your card",
                Expected(
                    amountPaise = paise("980.00"),
                    payee = "Sharma Medicals Demo",
                    transactionDate = on("2026-11-09"),
                ),
                alert = BankAlert.CARD_SPEND,
            )
            message(
                12,
                ExpectedCategory.MONEY,
                "VELVETOAK | UPI | Rs 27.00 paid to tea.cart@demobank | A/C XX6641 | 10-Nov-26",
                Expected(amountPaise = paise("27.00"), payee = "tea.cart@demobank", transactionDate = on("2026-11-10")),
                alert = BankAlert.UPI,
            )
            message(
                13,
                ExpectedCategory.MONEY,
                "VELVETOAK | Cash withdrawn Rs 8,000.00 | ATM VO19 | A/C XX6641 | 11-Nov-26",
                Expected(amountPaise = paise("8000.00"), transactionDate = on("2026-11-11")),
                alert = BankAlert.ATM,
            )
            message(
                14,
                ExpectedCategory.MONEY,
                "VELVETOAK | Balance enquiry | A/C XX6641 | Avl Bal Rs 5,14,902.10",
                Expected(amountPaise = paise("514902.10")),
                alert = BankAlert.BALANCE,
            )
            message(
                15,
                ExpectedCategory.MONEY,
                "VELVETOAK | Low balance | A/C XX6641 | Rs 12.00 left",
                Expected(amountPaise = paise("12.00")),
                alert = BankAlert.LOW_BALANCE,
            )
            message(
                16,
                ExpectedCategory.MONEY,
                "VELVETOAK | Card XX2873 | Amount due Rs 19,761.00 | Last date 09-Dec-26",
                Expected(amountPaise = paise("19761.00"), dueDate = on("2026-12-09")),
                alert = BankAlert.BILL_DUE,
            )
            message(
                2,
                ExpectedCategory.OTP,
                "4418 is your OTP to reset the PIN of Velvetoak card XX2873. Never share it.",
                Expected(codes = listOf("4418")),
                alert = BankAlert.OTP,
            )
        }
