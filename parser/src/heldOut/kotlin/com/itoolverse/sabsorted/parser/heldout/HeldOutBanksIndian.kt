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

/** Held-out banks that write in Hinglish or Hindi. */
val heldOutBanksIndian: List<Draft> =
    family("bank-sunmeadow", Language.HINGLISH, businessSender("DMSUNM", SenderType.SERVICE)) {
        message(
            ExpectedCategory.MONEY,
            "Namaste! Sunmeadow se kharch ki khabar: 3 Nov 2026 ko khata 2269 se ₹1,480 nikal kar" +
                " Harit Nursery pahunche.",
            Expected(amountPaise = paise("1480"), payee = "Harit Nursery", transactionDate = on("2026-11-03")),
        )
        message(
            ExpectedCategory.MONEY,
            "Namaste! Khushkhabri, 4 Nov 2026 ko Ravi ki taraf se ₹6,250 khata 2269 me jud gaye." +
                " Sunmeadow",
            Expected(amountPaise = paise("6250"), payee = "Ravi", transactionDate = on("2026-11-04")),
        )
        message(
            ExpectedCategory.MONEY,
            "Namaste! Card 5093 ghisa gaya: ₹2,999, Threadloom, 5 Nov 2026. Ab limit me ₹47,001" +
                " baaki. Sunmeadow",
            Expected(amountPaise = paise("2999"), payee = "Threadloom", transactionDate = on("2026-11-05")),
        )
        message(
            ExpectedCategory.MONEY,
            "Namaste! QR scan safal, ₹90 gaye doodh.dairy@demobank ke paas, 6 Nov 2026. Sunmeadow" +
                " khata 2269",
            Expected(amountPaise = paise("90"), payee = "doodh.dairy@demobank", transactionDate = on("2026-11-06")),
        )
        message(
            ExpectedCategory.MONEY,
            "Namaste! Machine se note nikal gaye, kul ₹6,500, 7 Nov 2026, khata 2269. Sunmeadow",
            Expected(amountPaise = paise("6500"), transactionDate = on("2026-11-07")),
        )
        message(
            ExpectedCategory.MONEY,
            "Namaste! Poochhne par bata dein, khata 2269 ki jama raashi ₹82,345 hai. Sunmeadow",
            Expected(amountPaise = paise("82345")),
        )
        message(
            ExpectedCategory.MONEY,
            "Namaste! Gullak lagbhag khali hai, khata 2269 me bas ₹44. Sunmeadow",
            Expected(amountPaise = paise("44")),
        )
        message(
            ExpectedCategory.MONEY,
            "Namaste! Card 5093 wala hisaab ₹7,777 chukana baaki hai, mohlat 4 Dec 2026 tak." +
                " Sunmeadow",
            Expected(amountPaise = paise("7777"), dueDate = on("2026-12-04")),
        )
        message(
            ExpectedCategory.OTP,
            "Namaste! Naya device jodne ki chaabi hai 317804. Sirf aap dekhein. Sunmeadow",
            Expected(codes = listOf("317804")),
        )
    } +
        family("bank-ironwillow", Language.HINDI, businessSender("DMIRNW", SenderType.TRANSACTIONAL)) {
            message(
                ExpectedCategory.MONEY,
                "प्रिय ग्राहक, दिनांक 08-11-26 को आपकी जमा पूंजी (अंतिम अंक 1187) में से 2,40,000" +
                    " रुपये नीला ट्रैवल्स की ओर गए। Ironwillow",
                Expected(amountPaise = paise("240000"), payee = "नीला ट्रैवल्स", transactionDate = on("2026-11-08")),
            )
            message(
                ExpectedCategory.MONEY,
                "प्रिय ग्राहक, दिनांक 09-11-26 को रवि से 1,100 रुपये प्राप्त हुए, खाता अंतिम अंक" +
                    " 1187। आयरनविलो",
                Expected(amountPaise = paise("1100"), payee = "रवि", transactionDate = on("2026-11-09")),
            )
            message(
                ExpectedCategory.MONEY,
                "प्रिय ग्राहक, आपके क्रेडिट कार्ड (7420) से चाय जंक्शन पर 260 रुपये की खरीद दर्ज हुई," +
                    " 10-11-26। उपलब्ध लिमिट 58,740 रुपये। आयरनविलो",
                Expected(amountPaise = paise("260"), payee = "चाय जंक्शन", transactionDate = on("2026-11-10")),
            )
            message(
                ExpectedCategory.MONEY,
                "प्रिय ग्राहक, यूपीआई पता kirana.shop@demobank पर 345 रुपये पहुँचा दिए गए, 11-11-26।" +
                    " आयरनविलो",
                Expected(
                    amountPaise = paise("345"),
                    payee = "kirana.shop@demobank",
                    transactionDate = on("2026-11-11"),
                ),
            )
            message(
                ExpectedCategory.MONEY,
                "प्रिय ग्राहक, नकद निकासी 4,500 रुपये, दिनांक 12-11-26, खाता अंतिम अंक 1187। आयरनविलो",
                Expected(amountPaise = paise("4500"), transactionDate = on("2026-11-12")),
            )
            message(
                ExpectedCategory.MONEY,
                "प्रिय ग्राहक, इस समय आपके खाते (1187) की शेष धनराशि 33,615 रुपये है। आयरनविलो",
                Expected(amountPaise = paise("33615")),
            )
            message(
                ExpectedCategory.MONEY,
                "प्रिय ग्राहक, खाता 1187 लगभग खाली है, सिर्फ़ 18 रुपये शेष। आयरनविलो",
                Expected(amountPaise = paise("18")),
            )
            message(
                ExpectedCategory.MONEY,
                "प्रिय ग्राहक, कार्ड 7420 की देय राशि 5,050 रुपये १५-१२-२६ से पहले जमा करें। आयरनविलो",
                Expected(amountPaise = paise("5050"), dueDate = on("2026-12-15")),
            )
            message(
                ExpectedCategory.OTP,
                "प्रिय ग्राहक, पासवर्ड बदलने हेतु गुप्त अंक ५२९१०७ भरें। आयरनविलो",
                Expected(codes = listOf("529107")),
            )
        }
