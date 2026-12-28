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

/** Held-out notices and odd senders. */
val heldOutGeneral: List<Draft> =
    family("bulletin-en", Language.ENGLISH, businessSender("DMGOVT", SenderType.GOVERNMENT)) {
        message(
            1,
            ExpectedCategory.GENERAL,
            "Heat advisory: stay indoors between noon and three, and drink plenty of water.",
        )
        message(
            2,
            ExpectedCategory.GENERAL,
            "Your service ticket was closed. Tell us how we did.",
            from = businessSender("DMVOXW", type = null),
        )
        message(
            3,
            ExpectedCategory.GENERAL,
            "Server maintenance tonight; nothing is needed from you.",
            from = "DemoShop",
        )
    } +
        family("bulletin-hl", Language.HINGLISH, businessSender("DMSEVA", SenderType.GOVERNMENT)) {
            message(
                5,
                ExpectedCategory.GENERAL,
                "Zaroori soochna, poora padhein. Agle mahine se hamare kendra par kaam karne ka" +
                    " tareeka badal raha hai. Subah ke samay sirf buzurg aur mahilaon ke liye alag khidki" +
                    " khulegi, baaki log dopahar ke baad aayein. Apne saath purani raseed ki photocopy" +
                    " layein, asli kagaz ghar par hi rakhein. Kendra ke bahar baithe kisi bhi vyakti ko" +
                    " form bharwane ke paise na dein, yeh seva bilkul muft hai. Phone par koi aapse" +
                    " password, code ya bank ki jaankari maange to turant mana kar dein, hamara koi" +
                    " karmchari aisa nahi poochhta. Baarish ke dino me kendra ke samay me badlav ho sakta" +
                    " hai, uski khabar alag se di jayegi. Jin logon ka kaam pichhle hafte adhoora reh" +
                    " gaya tha, unhe dobara line me lagne ki zaroorat nahi hai, woh seedha khidki number" +
                    " do par jaayein. Sahyog ke liye dhanyavaad.",
            )
            message(
                6,
                ExpectedCategory.GENERAL,
                "Aapki arzi mil gayi hai, jaanch jaari hai.",
                from = "51888",
            )
            message(
                7,
                ExpectedCategory.GENERAL,
                "Network me thodi dikkat hai, hum theek kar rahe hain.",
                from = businessSender("DMVOXW", SenderType.SERVICE),
            )
        } +
        family("bulletin-hi", Language.HINDI, businessSender("DMKITS", SenderType.GOVERNMENT)) {
            message(
                8,
                ExpectedCategory.GENERAL,
                "मतदान अवश्य करें। आपका एक वोट मायने रखता है।",
            )
            message(
                9,
                ExpectedCategory.GENERAL,
                "सूचना: कार्यालय का पता बदल गया है।",
                from = "",
            )
            message(
                10,
                ExpectedCategory.GENERAL,
                "पुस्तकालय की किताब लौटाने का समय हो गया है।",
                from = "Demo Alerts",
            )
        } +
        family("bulletin-ta", Language.OTHER, businessSender("1000009", SenderType.GOVERNMENT)) {
            message(
                4,
                ExpectedCategory.GENERAL,
                "வெள்ள எச்சரிக்கை: ஆற்றங்கரைக்கு செல்ல வேண்டாம். - Demo District Office",
                from = businessSender("1000009", SenderType.GOVERNMENT),
            )
        } +
        family("bulletin-blank", Language.ENGLISH, "50999") {
            message(
                11,
                ExpectedCategory.GENERAL,
                "...",
                from = "50999",
            )
        }
