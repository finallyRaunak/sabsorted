// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender

/** Government notices, service notices and odd senders of the practice set. */
val practiceGeneral: List<Draft> =
    family("notice-mixed-en", Language.ENGLISH, businessSender("DMGOVT", SenderType.GOVERNMENT)) {
        message(
            1,
            ExpectedCategory.GENERAL,
            "Demo District Office: water supply will be off in Ward 7 on 14 Nov from 9 am to 2" +
                " pm.",
        )
        message(
            2,
            ExpectedCategory.GENERAL,
            "Fernline Fiber service notice. We will replace the cabinet that serves your lane" +
                " this week. Your connection may drop for short periods between 11 in the morning and" +
                " 4 in the afternoon. You do not have to restart the router, change any setting or be" +
                " at home. Our staff will not ask for a password or a code, and they will not ask to" +
                " enter your flat. If the lights on the router stay red after the work is over," +
                " switch it off, wait for one minute and switch it on again. If that does not help," +
                " raise a ticket from the app and choose the option for line faults. Days lost" +
                " because of this work will be added to your plan automatically, so there is nothing" +
                " to claim and no form to fill. We are sorry for the trouble and thank you for" +
                " staying with Fernline.",
            from = businessSender("DMFIBR", SenderType.SERVICE),
        )
        message(
            3,
            ExpectedCategory.GENERAL,
            "You have used 80% of today's data.",
            from = businessSender("DMVOXW", SenderType.SERVICE),
        )
        message(
            4,
            ExpectedCategory.GENERAL,
            "Booking desk closed on Sunday.",
            from = "51888",
        )
        message(
            5,
            ExpectedCategory.GENERAL,
            "Service message test from our new system.",
            from = "DEMOINFO",
        )
        message(
            6,
            ExpectedCategory.GENERAL,
            "Your request has been noted.",
            from = "",
        )
    } +
        family("notice-mixed-hl", Language.HINGLISH, businessSender("DMSEVA", SenderType.GOVERNMENT)) {
            message(
                8,
                ExpectedCategory.GENERAL,
                "Demo Seva Kendra: somvaar ko kendra band rahega.",
            )
            message(
                9,
                ExpectedCategory.GENERAL,
                "Matdata suchi me apna naam 30 November tak jaanch lein.",
                from = businessSender("1000009", SenderType.GOVERNMENT),
            )
            message(
                10,
                ExpectedCategory.GENERAL,
                "Aapka complaint number 90412 darj ho gaya hai.",
                from = businessSender("DMGASS", type = null),
            )
            message(
                11,
                ExpectedCategory.GENERAL,
                "Aaj raat 2 baje se 4 baje tak app band rahega.",
                from = "Demo Alerts",
            )
        } +
        family("notice-mixed-hi", Language.HINDI, businessSender("DMGOVT", SenderType.GOVERNMENT)) {
            message(
                12,
                ExpectedCategory.GENERAL,
                "ज़िला कार्यालय: कल से टीकाकरण शिविर पंचायत भवन में लगेगा।",
            )
            message(
                13,
                ExpectedCategory.GENERAL,
                "डेंगू से बचें, घर के आसपास पानी जमा न होने दें।",
                from = businessSender("DMSEVA", SenderType.GOVERNMENT),
            )
            message(
                14,
                ExpectedCategory.GENERAL,
                "आपकी शिकायत दर्ज कर ली गई है।",
                from = businessSender("DMFIBR", SenderType.SERVICE),
            )
            message(
                15,
                ExpectedCategory.GENERAL,
                "सेवा केंद्र रविवार को बंद रहेगा।",
                from = "50999",
            )
        } +
        family("notice-bn", Language.OTHER, businessSender("DMKITS", SenderType.GOVERNMENT)) {
            message(
                7,
                ExpectedCategory.GENERAL,
                "জেলা অফিস: ঝড়ের সতর্কতা। আজ রাতে বাইরে বেরোবেন না। - Demo District Office",
                from = businessSender("DMKITS", SenderType.GOVERNMENT),
            )
        }
