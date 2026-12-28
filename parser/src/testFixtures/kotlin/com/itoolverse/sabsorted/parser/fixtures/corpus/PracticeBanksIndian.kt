// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender

/** Banks of the practice set that write in Hinglish or Hindi. */
val practiceBanksIndian: List<Draft> =
    family("bank-tidewell", Language.HINGLISH, businessSender("DMTIDE", SenderType.TRANSACTIONAL)) {
        message(
            41,
            ExpectedCategory.MONEY,
            "Tidewell: aapke khaate XX3304 se Rs 850 kat gaye, Gupta Kirana Demo ko, 06-11-26." +
                " Bacha Rs 7,150.",
            Expected(amountPaise = paise("850"), payee = "Gupta Kirana Demo", transactionDate = on("2026-11-06")),
            alert = BankAlert.DEBIT,
        )
        message(
            42,
            ExpectedCategory.MONEY,
            "Tidewell: aapke khaate XX3304 me Rs 15,000 aa gaye hain, Imran ne bheje, 07-11-26.",
            Expected(amountPaise = paise("15000"), payee = "Imran", transactionDate = on("2026-11-07")),
            alert = BankAlert.CREDIT,
        )
        message(
            43,
            ExpectedCategory.MONEY,
            "Tidewell card XX2207 se Rs 1,899 ka kharcha ZippyBasket par hua 08-11-26 ko. Bachi" +
                " limit Rs 23,101.",
            Expected(amountPaise = paise("1899"), payee = "ZippyBasket", transactionDate = on("2026-11-08")),
            alert = BankAlert.CARD_SPEND,
        )
        message(
            44,
            ExpectedCategory.MONEY,
            "Aapne UPI se Rs 40 auto.wala@demobank ko bheje, 09-11-26. Tidewell khaata XX3304.",
            Expected(amountPaise = paise("40"), payee = "auto.wala@demobank", transactionDate = on("2026-11-09")),
            alert = BankAlert.UPI,
        )
        message(
            45,
            ExpectedCategory.MONEY,
            "Tidewell ATM se Rs 2,500 nikaale gaye, khaata XX3304, tareekh 10-11-26.",
            Expected(amountPaise = paise("2500"), transactionDate = on("2026-11-10")),
            alert = BankAlert.ATM,
        )
        message(
            46,
            ExpectedCategory.MONEY,
            "Tidewell khaata XX3304 ka balance abhi Rs 19,760 hai.",
            Expected(amountPaise = paise("19760")),
            alert = BankAlert.BALANCE,
        )
        message(
            47,
            ExpectedCategory.MONEY,
            "Dhyan dein: Tidewell khaata XX3304 me sirf Rs 120 bache hain. Minimum balance banaye" +
                " rakhein.",
            Expected(amountPaise = paise("120")),
            alert = BankAlert.LOW_BALANCE,
        )
        message(
            48,
            ExpectedCategory.MONEY,
            "Tidewell card XX2207 ka bill Rs 6,310 hai. 25-11-26 tak bhar dein, warna late fee" +
                " lagegi.",
            Expected(amountPaise = paise("6310"), dueDate = on("2026-11-25")),
            alert = BankAlert.BILL_DUE,
        )
        message(
            6,
            ExpectedCategory.OTP,
            "Tidewell app me login ke liye aapka OTP 228640 hai. Kisi ko mat batayein.",
            Expected(codes = listOf("228640")),
            alert = BankAlert.OTP,
        )
    } +
        family("bank-pebbleford", Language.HINGLISH, businessSender("DMPEBL", SenderType.SERVICE, prefix = "BZ")) {
            message(
                49,
                ExpectedCategory.MONEY,
                "Pebbleford Bank: Rs.3,75,000 aapke a/c 9902 se debit hua (12/11/26), payment Harit" +
                    " Nursery ko gaya.",
                Expected(amountPaise = paise("375000"), payee = "Harit Nursery", transactionDate = on("2026-11-12")),
                alert = BankAlert.DEBIT,
            )
            message(
                50,
                ExpectedCategory.MONEY,
                "Pebbleford Bank: badhai ho, Rs.1.5 lakh aapke a/c 9902 me credit ho gaya hai" +
                    " (13/11/26).",
                Expected(amountPaise = paise("150000"), transactionDate = on("2026-11-13")),
                alert = BankAlert.CREDIT,
            )
            message(
                51,
                ExpectedCategory.MONEY,
                "Pebbleford Bank: card 1256 use hua, Rs.320, MunchMitra, 14/11/26. Agar aapne nahi" +
                    " kiya to card block karein.",
                Expected(amountPaise = paise("320"), payee = "MunchMitra", transactionDate = on("2026-11-14")),
                alert = BankAlert.CARD_SPEND,
            )
            message(
                52,
                ExpectedCategory.MONEY,
                "Pebbleford Bank: UPI se Rs.2,100 Kabir ko transfer ho gaye (15/11/26), a/c 9902.",
                Expected(amountPaise = paise("2100"), payee = "Kabir", transactionDate = on("2026-11-15")),
                alert = BankAlert.UPI,
            )
            message(
                53,
                ExpectedCategory.MONEY,
                "Pebbleford Bank: ATM se Rs.7,000 cash nikla, a/c 9902, 16/11/26. Balance Rs.44,210.",
                Expected(amountPaise = paise("7000"), transactionDate = on("2026-11-16")),
                alert = BankAlert.ATM,
            )
            message(
                54,
                ExpectedCategory.MONEY,
                "Pebbleford Bank: a/c 9902 me aaj ka balance Rs.44,210 hai. Puri detail" +
                    " https://pebbleford.example/a par dekhein.",
                Expected(amountPaise = paise("44210")),
                alert = BankAlert.BALANCE,
            )
            message(
                55,
                ExpectedCategory.MONEY,
                "Pebbleford Bank: a/c 9902 ka balance kam hai, sirf Rs.310 bacha hai. Jaldi paise" +
                    " daalein.",
                Expected(amountPaise = paise("310")),
                alert = BankAlert.LOW_BALANCE,
            )
            message(
                56,
                ExpectedCategory.MONEY,
                "Pebbleford Bank: aapki EMI Rs.4,560 ki aakhri tareekh 30/11/26 hai, a/c 9902 me" +
                    " paise rakhein.",
                Expected(amountPaise = paise("4560"), dueDate = on("2026-11-30")),
                alert = BankAlert.BILL_DUE,
            )
            message(
                7,
                ExpectedCategory.OTP,
                "Rs.1,250 ke payment ke liye OTP 661029 daalein. Pebbleford Bank kabhi OTP nahi" +
                    " maangta.",
                Expected(codes = listOf("661029"), amountPaise = paise("1250")),
                alert = BankAlert.OTP,
            )
        } +
        family("bank-neemgrove", Language.HINDI, businessSender("DMNEEM", SenderType.TRANSACTIONAL)) {
            message(
                57,
                ExpectedCategory.MONEY,
                "नीमग्रोव बैंक: आपके खाते XX5043 से ₹750 कटे, शर्मा मेडिकल को भुगतान, 17-11-26।",
                Expected(amountPaise = paise("750"), payee = "शर्मा मेडिकल", transactionDate = on("2026-11-17")),
                alert = BankAlert.DEBIT,
            )
            message(
                58,
                ExpectedCategory.MONEY,
                "नीमग्रोव बैंक: आपके खाते XX5043 में ₹12,000 जमा हुए, भेजने वाली आशा, 18-11-26।",
                Expected(amountPaise = paise("12000"), payee = "आशा", transactionDate = on("2026-11-18")),
                alert = BankAlert.CREDIT,
            )
            message(
                59,
                ExpectedCategory.MONEY,
                "नीमग्रोव बैंक: कार्ड XX8876 से ₹999 का खर्च थ्रेडलूम पर, 19-11-26। बची सीमा ₹41,001।",
                Expected(amountPaise = paise("999"), payee = "थ्रेडलूम", transactionDate = on("2026-11-19")),
                alert = BankAlert.CARD_SPEND,
            )
            message(
                60,
                ExpectedCategory.MONEY,
                "नीमग्रोव बैंक: UPI से ₹60 sabzi.wala@demobank को भेजे गए, 20-11-26।",
                Expected(amountPaise = paise("60"), payee = "sabzi.wala@demobank", transactionDate = on("2026-11-20")),
                alert = BankAlert.UPI,
            )
            message(
                61,
                ExpectedCategory.MONEY,
                "नीमग्रोव बैंक: एटीएम से ₹३,००० निकाले गए, खाता XX५०४३, तारीख २१-११-२६।",
                Expected(amountPaise = paise("3000"), transactionDate = on("2026-11-21")),
                alert = BankAlert.ATM,
            )
            message(
                62,
                ExpectedCategory.MONEY,
                "नीमग्रोव बैंक: खाता XX5043 में उपलब्ध राशि ₹26,431 है।",
                Expected(amountPaise = paise("26431")),
                alert = BankAlert.BALANCE,
            )
            message(
                63,
                ExpectedCategory.MONEY,
                "नीमग्रोव बैंक: खाता XX5043 में केवल ₹95 बचे हैं। न्यूनतम राशि बनाए रखें।",
                Expected(amountPaise = paise("95")),
                alert = BankAlert.LOW_BALANCE,
            )
            message(
                64,
                ExpectedCategory.MONEY,
                "नीमग्रोव बैंक: कार्ड XX8876 का बकाया ₹4,208 है, अंतिम तारीख 02-12-26।",
                Expected(amountPaise = paise("4208"), dueDate = on("2026-12-02")),
                alert = BankAlert.BILL_DUE,
            )
            message(
                8,
                ExpectedCategory.OTP,
                "नीमग्रोव बैंक: लॉगिन के लिए आपका ओटीपी 740318 है। इसे किसी को न बताएं।",
                Expected(codes = listOf("740318")),
                alert = BankAlert.OTP,
            )
        }
