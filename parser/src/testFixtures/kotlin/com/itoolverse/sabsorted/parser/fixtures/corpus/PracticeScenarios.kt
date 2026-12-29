// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

/** Messages whose result depends on what the phone knows about the sender, or on a code that cannot be read. */
val practiceScenarios: List<Draft> =
    family("scenario-people-en", Language.ENGLISH, phoneSender(n = 30)) {
        message(
            901,
            ExpectedCategory.PEOPLE,
            "Your OTP for the gate is 605142, the guard will ask for it.",
            Expected(codes = listOf("605142")),
            contact = Contact.SAVED,
        )
        message(
            902,
            ExpectedCategory.PEOPLE,
            "Your account will be blocked today. Update here: https://kyc-desk.example/form",
            Expected(suspicious = true, warnings = setOf(Warning.SUSPICIOUS_LINK, Warning.SENDER_MISMATCH)),
            from = phoneSender(n = 31),
            contact = Contact.UNKNOWN,
        )
        message(
            903,
            ExpectedCategory.PEOPLE,
            "Your SIM gets blocked if two forms are open, so use this one: https://forms.example/sim",
            Expected(suspicious = true, warnings = setOf(Warning.SUSPICIOUS_LINK)),
            from = phoneSender(n = 32),
            wroteTo = true,
        )
    } +
        family("scenario-code-en", Language.ENGLISH, businessSender("DMZIPB", SenderType.SERVICE)) {
            message(
                901,
                ExpectedCategory.ORDERS,
                "OTP for order 7316 will come by SMS once the parcel is out for delivery.",
                Expected(codeProtected = true),
            )
        }
