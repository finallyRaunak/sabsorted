// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.money.readMoney
import com.itoolverse.sabsorted.parser.text.MessageText
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Codes written close up, in pieces, between stars, or in a form of their own. */
class CodeSpellingTest {
    @Test
    fun `a plainly stated code is read however it is written`() =
        assertCodes(
            "OTP is338812" to "338812",
            "OTP is **338812**" to "338812",
            "OTP is 33 88 12" to "338812",
            "OTP: 33 88 12" to "338812",
            "PIN for your ride: 8812" to "8812",
            "2210 is the code to collect your lab report" to "2210",
            "Gate pass code 4410" to "4410",
            "delivery ka code 4410 hai" to "4410",
            "आपका पासवर्ड रीसेट कोड है: 440199" to "440199",
        )

    @Test
    fun `what only looks alike stays as it was`() =
        assertCodes(
            "Your flight AI is3388 today" to "",
            "OTP sent to a/c **338812" to "",
            "Seats 33 88 12 are booked" to "",
            "OTP sent. Call 33 88 12" to "",
            "OTP for dates 12 10 26 27" to "",
            "PIN for your area: 411001" to "",
            "PIN for your ride is shared by the driver at 8812" to "",
            "2210 is the code of conduct section" to "",
            "Our pass code 4410 offer: get 50% off" to "",
            "delivery ka status code 4410 hai" to "",
            "आपका पिन कोड है: 440199" to "",
            "आपका कूपन कोड है: 440199" to "",
        )

    @Test
    fun `a code between stars is no account number`() {
        val text = MessageText.of("OTP is **338812**")
        assertNull(readMoney(text, null, null).accountDigits)
    }
}
