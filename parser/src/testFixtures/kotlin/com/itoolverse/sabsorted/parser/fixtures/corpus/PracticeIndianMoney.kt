// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Money, bills and codes as senders and people write them in Hindi, Hinglish, a mix of both and English. */
val practiceIndianMoney: List<Draft> =
    family("indian-money-hi-bank", Language.HINDI, businessSender("DMQUIL", SenderType.TRANSACTIONAL)) {
        message(
            701,
            ExpectedCategory.MONEY,
            "आपके खाते XX5120 से ₹1,250 डेबिट किए गए हैं। भुगतान शर्मा जनरल स्टोर को " +
                "किया गया। दिनांक 03-11-26।",
            Expected(
                amountPaise = paise("1250"),
                payee = "शर्मा जनरल स्टोर",
                transactionDate = on("2026-11-03"),
            ),
        )
        message(
            702,
            ExpectedCategory.MONEY,
            "प्रिय ग्राहक, आपके खाते XX5120 में रु. 18,500.00 वेतन के रूप में जमा किए " +
                "गए। उपलब्ध बैलेंस रु. 22,310.00",
            Expected(
                amountPaise = paise("18500"),
            ),
        )
        message(
            703,
            ExpectedCategory.MONEY,
            "UPI से ₹300 मोहन डेयरी को भेजे गए। खाता XX5120, 04-11-26",
            Expected(
                amountPaise = paise("300"),
                payee = "मोहन डेयरी",
                transactionDate = on("2026-11-04"),
            ),
        )
    } +
        family("indian-money-hi-bill", Language.HINDI, businessSender("DMGRID", SenderType.SERVICE)) {
            message(
                704,
                ExpectedCategory.MONEY,
                "आपका बिजली बिल ₹1,840 का बन गया है। कृपया 20-11-26 तक भुगतान करें।",
                Expected(
                    amountPaise = paise("1840"),
                    dueDate = on("2026-11-20"),
                ),
            )
            message(
                705,
                ExpectedCategory.MONEY,
                "आपके क्रेडिट कार्ड XX7781 का कुल बकाया ₹9,420 है। भुगतान की अंतिम तिथि " +
                    "18-11-26 है।",
                Expected(
                    amountPaise = paise("9420"),
                    dueDate = on("2026-11-18"),
                ),
            )
            message(
                706,
                ExpectedCategory.MONEY,
                "आपका रिचार्ज प्लान कल समाप्त हो जाएगा। सेवा चालू रखने के लिए ₹239 का " +
                    "रिचार्ज करें।",
                Expected(
                    amountPaise = paise("239"),
                    dueDate = on("2026-11-11"),
                ),
            )
            message(
                707,
                ExpectedCategory.MONEY,
                "रसोई गैस का बिल ₹1,103 बकाया है। 25 नवंबर से पहले जमा कर दें।",
                Expected(
                    amountPaise = paise("1103"),
                    dueDate = on("2026-11-25"),
                ),
            )
        } +
        family("indian-money-hi-refund", Language.HINDI, businessSender("DMTHRD", SenderType.SERVICE)) {
            message(
                708,
                ExpectedCategory.ORDERS,
                "आपके ऑर्डर का ₹649 रिफंड आपके बैंक खाते में जमा कर दिया गया है।",
                Expected(
                    amountPaise = paise("649"),
                ),
            )
        } +
        family("indian-money-hi-code", Language.HINDI, businessSender("DMQUIL", SenderType.TRANSACTIONAL)) {
            message(
                709,
                ExpectedCategory.OTP,
                "लेन-देन के लिए आपका ओटीपी 553201 है। इसे किसी के साथ साझा न करें।",
                Expected(
                    codes = listOf("553201"),
                ),
            )
            message(
                710,
                ExpectedCategory.OTP,
                "क्विलस्टोन ऐप में लॉगिन हेतु 7294 दर्ज करें। यह कोड 10 मिनट तक वैध है।",
                Expected(
                    codes = listOf("7294"),
                    validMinutes = 10,
                ),
            )
        } +
        family("indian-money-hi-talk", Language.HINDI, phoneSender(n = 701)) {
            message(
                711,
                ExpectedCategory.PEOPLE,
                "मैंने तुम्हें कल ₹500 भेज दिए थे, मिले क्या?",
                Expected(
                    amountPaise = paise("500"),
                ),
            )
        } +
        family("indian-money-hl-bank", Language.HINGLISH, businessSender("DMKITE", SenderType.TRANSACTIONAL)) {
            message(
                712,
                ExpectedCategory.MONEY,
                "Rs 720 aapke a/c XX5120 se kat gaye h, Raju Tea Stall ko payment hua " +
                    "05-11-26.",
                Expected(
                    amountPaise = paise("720"),
                    payee = "Raju Tea Stall",
                    transactionDate = on("2026-11-05"),
                ),
            )
            message(
                713,
                ExpectedCategory.MONEY,
                "Apke account XX9902 me 2,000 rupye credit ho gaye hain Harit Nursery se.",
                Expected(
                    amountPaise = paise("2000"),
                    payee = "Harit Nursery",
                ),
            )
        } +
        family("indian-money-hl-bill", Language.HINGLISH, businessSender("DMFIBR", SenderType.SERVICE)) {
            message(
                714,
                ExpectedCategory.MONEY,
                "Aapka mobile bill Rs 499 ka ban gaya hai, 22-11-26 tak jama karein warna " +
                    "late fee Rs 100 lagega.",
                Expected(
                    amountPaise = paise("499"),
                    dueDate = on("2026-11-22"),
                ),
            )
            message(
                715,
                ExpectedCategory.MONEY,
                "EMI reminder: aapki kist Rs 3,450 5 Dec ko aapke account se kat jayegi. " +
                    "Balance maintain rakhein.",
                Expected(
                    amountPaise = paise("3450"),
                    dueDate = on("2026-12-05"),
                ),
            )
            message(
                716,
                ExpectedCategory.MONEY,
                "Aapka DTH plan 2 din mein khatam hone wala hai. Aaj hi Rs 350 ka recharge " +
                    "karein.",
                Expected(
                    amountPaise = paise("350"),
                    dueDate = on("2026-11-10"),
                ),
            )
        } +
        family("indian-money-hl-refund", Language.HINGLISH, businessSender("DMTHRD", SenderType.SERVICE)) {
            message(
                717,
                ExpectedCategory.ORDERS,
                "Aapka refund Rs 1,299 process ho gaya hai, 3-5 din me aapke account me aa " +
                    "jayega.",
                Expected(
                    amountPaise = paise("1299"),
                ),
            )
            message(
                718,
                ExpectedCategory.GENERAL,
                "Payment nahi hua: aapka Rs 999 ka transaction fail ho gaya hai, paisa nahi " +
                    "kata.",
                Expected(
                    amountPaise = paise("999"),
                ),
            )
        } +
        family("indian-money-hl-code", Language.HINGLISH, businessSender("DMMNCH", SenderType.TRANSACTIONAL)) {
            message(
                719,
                ExpectedCategory.OTP,
                "Aapka login OTP 662019 h. Ise kisi ke sath share na kare.",
                Expected(
                    codes = listOf("662019"),
                ),
            )
            message(
                720,
                ExpectedCategory.OTP,
                "Delivery wale bhaiya ko code 8812 bata dena tabhi parcel milega.",
                Expected(
                    codes = listOf("8812"),
                ),
            )
        } +
        family("indian-money-hl-talk", Language.HINGLISH, phoneSender(n = 702)) {
            message(
                721,
                ExpectedCategory.PEOPLE,
                "bhai 1500 rupaye bhej diye hain gpay se, check kar lena",
                Expected(
                    amountPaise = paise("1500"),
                ),
            )
            message(
                722,
                ExpectedCategory.PEOPLE,
                "Kal ka khana 340 rs hua tha, tum 170 de dena",
                Expected(
                    amountPaise = paise("340"),
                ),
            )
        } +
        family("indian-money-mixed", Language.HINDI, businessSender("DMQUIL", SenderType.TRANSACTIONAL)) {
            message(
                723,
                ExpectedCategory.MONEY,
                "आपके A/c XX3304 से INR 4,500 debit हुआ है towards Nila Travels on 06-11-26.",
                Expected(
                    amountPaise = paise("4500"),
                    payee = "Nila Travels",
                    transactionDate = on("2026-11-06"),
                ),
            )
            message(
                724,
                ExpectedCategory.MONEY,
                "Dear Customer, आपका electricity bill Rs.2,275 due है, last date 19-11-26.",
                Expected(
                    amountPaise = paise("2275"),
                    dueDate = on("2026-11-19"),
                ),
            )
            message(
                725,
                ExpectedCategory.MONEY,
                "Metro ride के लिए आपके wallet से ₹150 कटे हैं।",
                Expected(
                    amountPaise = paise("150"),
                ),
            )
            message(
                726,
                ExpectedCategory.OTP,
                "OTP 304981 है आपके card XX2207 पर ₹5,600 के payment के लिए, share मत करें।",
                Expected(
                    codes = listOf("304981"),
                    amountPaise = paise("5600"),
                ),
            )
            message(
                727,
                ExpectedCategory.ORDERS,
                "Refund शुरू: आपके return के लिए Rs 420 आपके bank account में 2-3 दिन में " +
                    "credit होगा।",
                Expected(
                    amountPaise = paise("420"),
                ),
            )
        } +
        family("indian-money-en", Language.ENGLISH, businessSender("DMKITE", SenderType.TRANSACTIONAL)) {
            message(
                728,
                ExpectedCategory.MONEY,
                "Your Copperkite card XX4410 statement is ready. Total due Rs 12,640.00, " +
                    "minimum due Rs 640.00. Please pay by 21-11-26.",
                Expected(
                    amountPaise = paise("12640"),
                    dueDate = on("2026-11-21"),
                ),
            )
            message(
                729,
                ExpectedCategory.MONEY,
                "Rs 3,000 withdrawn at ATM on 07-11-26 using card ending 4410. Avl bal Rs " +
                    "14,220.50.",
                Expected(
                    amountPaise = paise("3000"),
                    transactionDate = on("2026-11-07"),
                ),
            )
            message(
                730,
                ExpectedCategory.MONEY,
                "Your water bill of Rs 560 for October is generated. Kindly pay before 17 " +
                    "Nov to avoid a penalty.",
                Expected(
                    amountPaise = paise("560"),
                    dueDate = on("2026-11-17"),
                ),
            )
            message(
                731,
                ExpectedCategory.MONEY,
                "We could not debit Rs 1,499 for your Fernline subscription as the bank " +
                    "declined it. Please retry.",
                Expected(
                    amountPaise = paise("1499"),
                ),
            )
            message(
                732,
                ExpectedCategory.MONEY,
                "Money received! Rs 850 from Meena has been credited to your UPI-linked " +
                    "account XX5120.",
                Expected(
                    amountPaise = paise("850"),
                    payee = "Meena",
                ),
            )
            message(
                733,
                ExpectedCategory.OTP,
                "Use 90417 to confirm your payee addition. Never share this code.",
                Expected(
                    codes = listOf("90417"),
                ),
            )
        } +
        family("indian-money-en-talk", Language.ENGLISH, phoneSender(n = 703)) {
            message(
                734,
                ExpectedCategory.PEOPLE,
                "Can you send me 2000 today? I will return it on Friday.",
            )
        }
