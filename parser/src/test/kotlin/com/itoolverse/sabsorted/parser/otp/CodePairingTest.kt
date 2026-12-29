// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** Each code word speaks of one number. */
class CodePairingTest {
    @Test
    fun `a code word takes the number stated with it and no other`() =
        assertCodes(
            "482915 is the OTP for your txn of Rs 500, avl bal: 12000" to "482915",
            "482915 is the OTP for login, support: 14448" to "482915",
            "4417 is OTP for your ride, trip: 88213" to "4417",
            "482915 OTP for login on Demo, user ID: 88213" to "482915",
            "4417 is OTP for delivery to Flat 402, Pune: 411001" to "4417",
            "482915 is the OTP for adding payee, limit: 25000" to "482915",
            "Dear user 482915 is the OTP, valid till: 1530" to "482915",
            "Use 482915 as OTP, balance: 12000" to "482915",
            "OTP for this txn is 482915, avl bal: 12000" to "482915",
            "OTP for trip 88213 is 4417, fare: 25000" to "4417",
            "Your OTP for NetBanking is 482915, user: 44210" to "482915",
            "Job 55821: OTP to close the visit is 9934" to "9934",
            "Demo Bank 4821 OTP for your txn is 482915" to "482915",
            "Demo Courier 88213 - OTP to receive is 4417" to "4417",
            "Your parcel 55821 OTP 4417" to "4417",
        )

    @Test
    fun `each of two code words takes its own number`() =
        assertCodes(
            "3812 is pickup code, delivery OTP is 9047" to "9047 3812",
            "Mobile OTP is 556210, email OTP for Demo is 7781" to "556210 7781",
            "Start OTP 1122. OTP to end the trip is 3344" to "3344 1122",
        )

    @Test
    fun `a list goes on through a comma only after a plural`() =
        assertCodes(
            "Your OTP is 482915, 14448 for help" to "482915",
            "OTPs are 4417, 5521" to "4417 5521",
            "Your codes: 4417, 5521" to "4417 5521",
            "OTP 4417 and 5521" to "4417 5521",
        )

    @Test
    fun `a number in another sentence has to stand like a code`() =
        assertCodes(
            "Your OTP below to log in:\n482915\nIP 4821 device" to "482915",
            "OTP to log in is below.\n482915 for your account" to "482915",
            "OTP sent. Enter 482915" to "482915",
            "OTP is mandatory for KYC. 25000 users done" to "",
            "Forgot OTP? Pune 411001 office" to "",
            "OTP service is free. Helpline no: 14448" to "",
            "Do not share this code. We have 44821 happy users" to "",
            "Do not share this OTP with anyone. 482915 for your card XX1234" to "482915",
        )

    @Test
    fun `a colon ends the name of a code, and a few names need only a use word`() =
        assertCodes(
            "Demo Bank: code 482915 to log in" to "482915",
            "Demo Store: code 4821 to verify your number" to "4821",
            "Demo Branch: code 4821" to "4821",
            "Demo Bank code 482915 to log in" to "482915",
            "Share service code 4821 with the technician" to "4821",
            "store code 4521" to "",
            "PIN: 4821" to "4821",
            "Entry PIN for your visitor is 4821" to "4821",
            "PIN code: 560001" to "",
            "Demo parking PIN 4821" to "",
        )
}
