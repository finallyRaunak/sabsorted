// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** A code word that ends its line speaks of the number that stands alone on the next one. */
class CodeNextLineTest {
    @Test
    fun `a number alone on the line after the code word is the code`() =
        assertCodes(
            "Your Kartly code is:\n\n338812" to "338812",
            "Your code:\n338812" to "338812",
            "Your login PIN is\n4412\nValid for 5 min" to "4412",
            "आपका कोड है\n338812" to "338812",
            "Aapka code hai\n338812" to "338812",
            "Your password\r\n338812." to "338812",
            "Your code is\n338812\nYour account will be blocked today if not verified. Call 1800 123 4567" to
                "338812",
        )

    @Test
    fun `other things on the next line stay what they are`() =
        assertCodes(
            "Your code:\nRs 500" to "",
            "Promo code:\n4826" to "",
            "PIN:\n411001" to "",
            "Your code:\n30/12/2026" to "",
            "Your code:\n9876 543 210" to "",
            "Your code:\n1800 123 4567" to "",
            "Your code:\n4412 items packed" to "",
            "Your code.\n338812" to "",
            "Do not share your code:\n338812" to "",
            "Enter the area code\n411001" to "",
            "Scan the code\nat counter 4412" to "",
            "Your code:\nhttps://demo.example/4412" to "",
            "Your code:\n2026" to "",
        )
}
