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

/** Held-out banks that write in English. */
val heldOutBanksEnglish: List<Draft> =
    family("bank-harbourlight", Language.ENGLISH, businessSender("DMHARB", SenderType.TRANSACTIONAL, prefix = "AD")) {
        message(
            ExpectedCategory.MONEY,
            "A purchase just left your pocket! Harbourlight acct ··7152 paid out INR 1,765.40;" +
                " recipient: Demo Fuel Point; value date 2026-11-02.",
            Expected(amountPaise = paise("1765.40"), payee = "Demo Fuel Point", transactionDate = on("2026-11-02")),
        )
        message(
            ExpectedCategory.MONEY,
            "Good news from Harbourlight: acct ··7152 is richer by INR 9,300.00 as of 2026-11-03," +
                " sender: Joseph.",
            Expected(amountPaise = paise("9300.00"), payee = "Joseph", transactionDate = on("2026-11-03")),
        )
        message(
            ExpectedCategory.MONEY,
            "Plastic ending 3348 tapped at Blue Lantern Cafe, INR 412.00, on 2026-11-04. Headroom" +
                " under your limit: INR 1,09,588.00. Harbourlight",
            Expected(amountPaise = paise("412.00"), payee = "Blue Lantern Cafe", transactionDate = on("2026-11-04")),
        )
        message(
            ExpectedCategory.MONEY,
            "Instant pay done. INR 2,75,000.00 moved from ··7152 to nila.travels@demobank, value" +
                " date 2026-11-05. Harbourlight",
            Expected(
                amountPaise = paise("275000.00"),
                payee = "nila.travels@demobank",
                transactionDate = on("2026-11-05"),
            ),
        )
        message(
            ExpectedCategory.MONEY,
            "Cash dispensed: INR 3,500.00, machine HL-77, acct ··7152, 2026-11-06. Count your" +
                " notes. Harbourlight",
            Expected(amountPaise = paise("3500.00"), transactionDate = on("2026-11-06")),
            arrival = on("2026-11-09"),
        )
        message(
            ExpectedCategory.MONEY,
            "Harbourlight snapshot for acct ··7152: funds you can use right now are INR" +
                " 61,020.75.",
            Expected(amountPaise = paise("61020.75")),
        )
        message(
            ExpectedCategory.MONEY,
            "Your Harbourlight cushion is thin. Acct ··7152 holds just INR 58.20 against an" +
                " upcoming standing order.",
            Expected(amountPaise = paise("58.20")),
        )
        message(
            ExpectedCategory.MONEY,
            "Time to settle plastic ending 3348. Outstanding INR 4,02,118.00; last date" +
                " 2026-12-03. Details: https://harbourlight.example/c",
            Expected(amountPaise = paise("402118.00"), dueDate = on("2026-12-03")),
        )
        message(
            ExpectedCategory.OTP,
            "Confirming it is you: type 90215 on the Harbourlight screen. This pass lapses in 180" +
                " seconds.",
            Expected(codes = listOf("90215")),
        )
    } +
        family("bank-velvetoak", Language.ENGLISH, businessSender("DMVOAK", type = null, prefix = "TM")) {
            message(
                ExpectedCategory.MONEY,
                "VOB TXN: -INR 2,20,00,000.00 | A/C **6641 | 07NOV26 | RTGS | FVG NILA TRAVELS |" +
                    " Velvetoak",
                Expected(
                    amountPaise = paise("22000000.00"),
                    payee = "Nila Travels",
                    transactionDate = on("2026-11-07"),
                ),
            )
            message(
                ExpectedCategory.MONEY,
                "VOB TXN: +INR 7,45,000.00 | A/C **6641 | 08NOV26 | NEFT | FROM ASHA | Velvetoak",
                Expected(amountPaise = paise("745000.00"), payee = "Asha", transactionDate = on("2026-11-08")),
            )
            message(
                ExpectedCategory.MONEY,
                "VOB CARD: **2873 | INR 980.00 | SHARMA MEDICALS DEMO | 09NOV26 | OPEN LIMIT INR" +
                    " 74,020.00 | Velvetoak",
                Expected(
                    amountPaise = paise("980.00"),
                    payee = "Sharma Medicals Demo",
                    transactionDate = on("2026-11-09"),
                ),
            )
            message(
                ExpectedCategory.MONEY,
                "VOB UPI: -INR 27.00 | A/C **6641 | 10NOV26 | VPA tea.cart@demobank | Velvetoak",
                Expected(amountPaise = paise("27.00"), payee = "tea.cart@demobank", transactionDate = on("2026-11-10")),
            )
            message(
                ExpectedCategory.MONEY,
                "VOB CASH: -INR 8,000.00 | ATM VO19 | A/C **6641 | 11NOV26 | Velvetoak",
                Expected(amountPaise = paise("8000.00"), transactionDate = on("2026-11-11")),
            )
            message(
                ExpectedCategory.MONEY,
                "VOB ENQUIRY: A/C **6641 | BALANCE INR 5,14,902.10 | Velvetoak",
                Expected(amountPaise = paise("514902.10")),
            )
            message(
                ExpectedCategory.MONEY,
                "VOB WARNING: A/C **6641 | BALANCE INR 12.00 | BELOW REQUIRED LEVEL | Velvetoak",
                Expected(amountPaise = paise("12.00")),
            )
            message(
                ExpectedCategory.MONEY,
                "VOB DUE: CARD **2873 | INR 19,761.00 | PAY ON OR BEFORE 09DEC26 | Velvetoak",
                Expected(amountPaise = paise("19761.00"), dueDate = on("2026-12-09")),
            )
            message(
                ExpectedCategory.OTP,
                "VOB SECURE: 4418 = CODE TO RESET YOUR PIN. 6 TRIES ONLY. Velvetoak",
                Expected(codes = listOf("4418")),
            )
        }
