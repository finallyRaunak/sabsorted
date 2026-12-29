// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/** The example table of section 5 of the sorting rules, in its order. */
class CodeExamplesTest {
    private val examples =
        listOf(
            "739204 is the OTP to pay Rs 1,240.00 at Green Leaf Cafe. Valid for 5 minutes." to "739204",
            "Kartly login code 482 915. Do not share it." to "482915",
            "आपका ओटीपी ४८२९१५ है। १० मिनट के लिए मान्य।" to "482915",
            "Aapka Safar Rail OTP 5521 hai, kisi ko na batayein." to "5521",
            "Pickup code 3812 and delivery OTP 9047 for your parcel." to "3812 9047",
            "Order 482915 placed on 27-12-2026." to "",
            "OTP for txn of INR 5,000.00 at Kartly on card XX1234 is 482915" to "482915",
            "Your OTP is A7B92K" to "A7B92K",
            "482915 is your Kartly code." to "482915",
            "Your PIN is 4821." to "4821",
            "Use 4821 to verify your number." to "4821",
            "Pickup code 3812 for your parcel." to "3812",
            "आपका कोड 482915 है" to "482915",
            "G-482915 is your Kartly verification code." to "482915",
            "OTP to log in to your account: 482915" to "482915",
            "OTP to verify your card: 4821" to "4821",
            "482915 is your OTP. Do not share it" to "482915",
            "OTP 482915 valid for 1800 seconds" to "482915",
            "Rs 500 debited from card XX1111. Not you? SMS BLOCK 4821 to +91 55500 00001. Never share OTP." to "",
            "Never share your OTP. Fraud? Call 1930." to "",
            "Document verification pending for application 583920" to "",
            "Order ID 482915" to "",
            "Ref no 482915" to "",
            "a/c no. 4821" to "",
            "Use code 482915 to reset your password" to "482915",
            "Use code 482915 to complete registration" to "482915",
            "Use code 482915 to access your account" to "482915",
            "OTP for your txn: 482915" to "482915",
            "OTP for your order: 4821" to "4821",
            "Delivery OTP for your order: 4821" to "4821",
            "Do not share this code with anyone: 482915" to "482915",
            "Your PIN for card ending 1234 is 4821" to "4821",
            "OTP for order 58213 is 482915" to "482915",
            "OTP for txn 482915" to "482915",
            "Your order 58213 is out for delivery. Share the delivery OTP sent earlier with our agent." to "",
            "Please share the delivery OTP for order 58213 with our agent." to "",
            "Your UPI PIN was changed. Ref number is 482915" to "",
        )

    @TestFactory
    fun `the examples of the rules give their codes`(): List<DynamicTest> =
        examples.mapIndexed { at, (body, expected) ->
            DynamicTest.dynamicTest("example ${at + 1}") {
                assertEquals(expected.split(' ').filter { it.isNotEmpty() }, values(body), "example ${at + 1}")
            }
        }
}
