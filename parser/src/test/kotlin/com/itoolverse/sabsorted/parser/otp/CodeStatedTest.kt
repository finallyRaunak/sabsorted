// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** A code stated beside other numbers, offer words, named codes and addresses. */
class CodeStatedTest {
    @Test
    fun `a number stated after a strong word wins over one that only stands before it`() =
        assertCodes(
            "Job 55821: OTP to close the visit is 9934" to "9934",
            "SR 4482193 OTP for closure is 4417" to "4417",
            "Trip 88213: OTP for your ride is 9047" to "9047",
            "Demo Bank 4821 OTP for your txn is 482915" to "482915",
            "Demo Courier 88213 - OTP to receive is 4417" to "4417",
            "Ticket TKT 77812: OTP to close is 9934" to "9934",
            "OTP for your login request: 482915" to "482915",
            "Verification code for your Demo Store: 482915" to "482915",
            "OTP to add Demo as merchant: 482915" to "482915",
            "OTP for your flight: 482915" to "482915",
            "OTP for login is 2024" to "2024",
            "OTP for your order delivery: 2015" to "2015",
            "Job: 55821, OTP 4417" to "4417",
        )

    @Test
    fun `a code word states one number only`() =
        assertCodes(
            "OTP is 482915, avl bal: 12000" to "482915",
            "Use OTP 4417, support: 14448" to "4417",
            "OTP 482915 for txn at store: 4521" to "482915",
            "Demo Bank 4821 OTP for your txn is 482915" to "482915",
            "Mobile OTP is 556210, email OTP for Demo is 7781" to "556210 7781",
            "Your OTP 4417, balance is 12000" to "4417",
            "OTP 4417, locker PIN is 5521" to "5521 4417",
            "Your codes are 1180 and 2291" to "1180 2291",
        )

    @Test
    fun `two codes are offered when each has a code word of its own`() =
        assertCodes(
            "3812 is pickup code, delivery OTP is 9047" to "9047 3812",
            "Mobile OTP is 556210, email OTP for Demo is 7781" to "556210 7781",
            "Start OTP 1122. OTP to end the trip is 3344" to "3344 1122",
            "Your parcel 55821 OTP 4417" to "4417",
        )

    @Test
    fun `win, offer and sale count only in the sentence of the number`() =
        assertCodes(
            "Share code 4821 with the delivery agent. Shop the sale on our app." to "4821",
            "Your PIN: 4821. Never share it. See the offer in app." to "4821",
            "Code: 330184 to log in. Win rewards daily!" to "330184",
            "Use code 4821 to accept your offer letter" to "4821",
            "Use code 9999 before 31 Dec and win" to "",
        )

    @Test
    fun `code and a number is enough alone only after a few words`() =
        assertCodes(
            "Code 4821" to "4821",
            "Demo Hall. Code: 4821" to "4821",
            *"your the this gate door entry exit access start stop end ride trip visitor guest locker unlock"
                .split(' ')
                .map { "Keep $it code 4821" to "4821" }
                .toTypedArray(),
            *"registration activation confirmation authorisation authorization handover return check-in boarding"
                .split(' ')
                .map { "Keep $it code 4821" to "4821" }
                .toTypedArray(),
            "aapka code 4821" to "4821",
            "आपका कोड 4821" to "4821",
            "पंजीकरण कोड 4821" to "4821",
            "गेट कोड 4821" to "4821",
            "एंट्री कोड 4821" to "4821",
            "Keep parking code 4821" to "",
            "Use parking code 4821" to "4821",
        )

    @Test
    fun `a number after a named code is never one, also with a use word`() =
        assertCodes(
            "client code 44821" to "",
            "Tracking code: 88213345. Use it to track" to "",
            "consumer code 44829130" to "",
            "scrip code 500325" to "",
            "Sort code 204471" to "",
            *"client consumer tracking scrip agent member centre center sort flight model batch bank store service"
                .split(' ')
                .map { "Use $it code 44821" to "" }
                .toTypedArray(),
        )

    @Test
    fun `plural codes are read`() =
        assertCodes(
            "Your codes are 1180 and 2291" to "1180 2291",
        )

    @Test
    fun `a number after a place in an address is not offered for standing near`() =
        assertCodes(
            "OTP delivery to Flat 402, Tower 1100, Gurugram 122001" to "",
            "OTP delivery for House 12, Sector 5, Noida 201301" to "",
            "OTP delivery: floor 3, Pune 411001" to "",
            "OTP delivery to Flat 402, Gurugram 122001, OTP is 482915" to "482915",
        )
}
