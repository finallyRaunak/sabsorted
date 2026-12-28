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

/** Held-out banks that write in Hinglish or Hindi. */
val heldOutBanksIndian: List<Draft> =
    family("bank-sunmeadow", Language.HINGLISH, businessSender("DMSUNM", SenderType.SERVICE)) {
        message(
            17,
            ExpectedCategory.MONEY,
            "Rs 1,480 debit hua: Sunmeadow a/c X2269, Harit Nursery ko payment, dinank 03/11/26." +
                " Shesh rashi Rs 20,140.",
            Expected(amountPaise = paise("1480"), payee = "Harit Nursery", transactionDate = on("2026-11-03")),
            alert = BankAlert.DEBIT,
        )
        message(
            18,
            ExpectedCategory.MONEY,
            "Rs 6,250 credit hua, Ravi se, a/c X2269, 04/11/26. -Sunmeadow",
            Expected(amountPaise = paise("6250"), payee = "Ravi", transactionDate = on("2026-11-04")),
            alert = BankAlert.CREDIT,
        )
        message(
            19,
            ExpectedCategory.MONEY,
            "Sunmeadow Card X5093 par Rs 2,999 spent @ Threadloom, 05/11/26. Bachi hui limit Rs" +
                " 47,001.",
            Expected(amountPaise = paise("2999"), payee = "Threadloom", transactionDate = on("2026-11-05")),
            alert = BankAlert.CARD_SPEND,
        )
        message(
            20,
            ExpectedCategory.MONEY,
            "UPI payment safal! Rs 90 doodh.dairy@demobank ko gaya, a/c X2269 se, 06/11/26. Ref" +
                " SM552. -Sunmeadow",
            Expected(amountPaise = paise("90"), payee = "doodh.dairy@demobank", transactionDate = on("2026-11-06")),
            alert = BankAlert.UPI,
        )
        message(
            21,
            ExpectedCategory.MONEY,
            "ATM withdrawal: Rs 6,500, a/c X2269, 07/11/26. Aapne nahi nikale? Turant bank ko" +
                " bataein. -Sunmeadow",
            Expected(amountPaise = paise("6500"), transactionDate = on("2026-11-07")),
            alert = BankAlert.ATM,
        )
        message(
            22,
            ExpectedCategory.MONEY,
            "Sunmeadow a/c X2269 ka available balance: Rs 82,345 (08/11/26 tak).",
            Expected(amountPaise = paise("82345")),
            alert = BankAlert.BALANCE,
        )
        message(
            23,
            ExpectedCategory.MONEY,
            "Low balance: a/c X2269 me sirf Rs 44 hain. Penalty se bachne ke liye balance" +
                " rakhein. -Sunmeadow",
            Expected(amountPaise = paise("44")),
            alert = BankAlert.LOW_BALANCE,
        )
        message(
            24,
            ExpectedCategory.MONEY,
            "Card X5093 ka bill aa gaya. Total due Rs 7,777, due date 04/12/26. Time par pay" +
                " karein. -Sunmeadow",
            Expected(amountPaise = paise("7777"), dueDate = on("2026-12-04")),
            alert = BankAlert.BILL_DUE,
        )
        message(
            3,
            ExpectedCategory.OTP,
            "317804 aapka OTP hai naya device jodne ke liye. Ise kisi se share na karein." +
                " -Sunmeadow",
            Expected(codes = listOf("317804")),
            alert = BankAlert.OTP,
        )
    } +
        family("bank-ironwillow", Language.HINDI, businessSender("DMIRNW", SenderType.TRANSACTIONAL)) {
            message(
                25,
                ExpectedCategory.MONEY,
                "खाता XX1187 से ₹2,40,000 कटे। प्राप्तकर्ता: नीला ट्रैवल्स। तारीख 08-11-26। -आयरनविलो",
                Expected(amountPaise = paise("240000"), payee = "नीला ट्रैवल्स", transactionDate = on("2026-11-08")),
                alert = BankAlert.DEBIT,
            )
            message(
                26,
                ExpectedCategory.MONEY,
                "जमा: ₹1,100, रवि से, खाता XX1187, 09-11-26। -आयरनविलो",
                Expected(amountPaise = paise("1100"), payee = "रवि", transactionDate = on("2026-11-09")),
                alert = BankAlert.CREDIT,
            )
            message(
                27,
                ExpectedCategory.MONEY,
                "क्रेडिट कार्ड XX7420: चाय जंक्शन पर ₹260 खर्च (10-11-26)। उपलब्ध लिमिट ₹58,740।" +
                    " -आयरनविलो",
                Expected(amountPaise = paise("260"), payee = "चाय जंक्शन", transactionDate = on("2026-11-10")),
                alert = BankAlert.CARD_SPEND,
            )
            message(
                28,
                ExpectedCategory.MONEY,
                "UPI: ₹345 kirana.shop@demobank को भेजे गए। खाता XX1187, दिनांक 11-11-26। -आयरनविलो",
                Expected(
                    amountPaise = paise("345"),
                    payee = "kirana.shop@demobank",
                    transactionDate = on("2026-11-11"),
                ),
                alert = BankAlert.UPI,
            )
            message(
                29,
                ExpectedCategory.MONEY,
                "एटीएम निकासी ₹4,500 | खाता XX1187 | 12-11-26 | -आयरनविलो",
                Expected(amountPaise = paise("4500"), transactionDate = on("2026-11-12")),
                alert = BankAlert.ATM,
            )
            message(
                30,
                ExpectedCategory.MONEY,
                "खाता XX1187 का बैलेंस: ₹33,615। -आयरनविलो",
                Expected(amountPaise = paise("33615")),
                alert = BankAlert.BALANCE,
            )
            message(
                31,
                ExpectedCategory.MONEY,
                "कम बैलेंस! खाता XX1187 में ₹18 बचे हैं। -आयरनविलो",
                Expected(amountPaise = paise("18")),
                alert = BankAlert.LOW_BALANCE,
            )
            message(
                32,
                ExpectedCategory.MONEY,
                "कार्ड XX7420 बिल: कुल देय ₹5,050, अंतिम तारीख १५-१२-२६। -आयरनविलो",
                Expected(amountPaise = paise("5050"), dueDate = on("2026-12-15")),
                alert = BankAlert.BILL_DUE,
            )
            message(
                4,
                ExpectedCategory.OTP,
                "५२९१०७ आपका ओटीपी है, पासवर्ड बदलने के लिए। किसी को न बताएं। -आयरनविलो",
                Expected(codes = listOf("529107")),
                alert = BankAlert.OTP,
            )
        }
