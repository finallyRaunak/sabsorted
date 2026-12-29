// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Test

/** Made-up messages where a job, trip, order, year, amount or address stands beside the code. */
class CodeBesideNumbersTest {
    @Test
    fun `messages with codes beside other numbers`() =
        assertCodes(
            "Work order 66102: technician OTP is 3058" to "3058",
            "Booking 772910 confirmed. Your check-in OTP: 6613" to "6613",
            "Ride 40281 with Ravi. Start code 7745" to "7745",
            "OTP to release order 55190 of Rs 1,499 is 208834" to "208834",
            "Demo Gas: cylinder booking 118820, delivery code 4471" to "4471",
            "Your 2027 membership renewal OTP is 550912" to "550912",
            "Policy 77120943 login OTP: 9021" to "9021",
            "Use OTP 3390 to collect consignment 8812004 from Gate 2" to "3390",
            "Appointment 4410 at Demo Clinic, 12 MG Road 560001. Entry code 8812" to "8812",
            "Token 5521. Your verification code is 660718" to "660718",
            "Trip CRN 92831 OTP 4410 Driver Sunil ${phoneSender(n = 21).takeLast(10)}" to "4410",
            "Demo Power complaint 66201: share OTP 7188 after repair" to "7188",
            "Installation request 55102. Closure OTP for engineer: 3904" to "3904",
            "Demo Bank: 2026 KYC drive. OTP for your update is 119283" to "119283",
            "Your OTP is 440918 for Rs 25,000 loan application 77120" to "440918",
            "Pickup OTP 2210 and drop OTP 8874 for parcel 66019" to "2210 8874",
            "Login code 5512 and transaction code 9090 for wallet 4421" to "5512 9090",
            "जॉब 55102: काम पूरा करने का ओटीपी 6120 है" to "6120",
            "ऑर्डर 88120 का डिलीवरी ओटीपी: 3345" to "3345",
            "आपका ट्रिप 7710 शुरू करने के लिए ओटीपी है 5081" to "5081",
            "Trip 8812 ke liye aapka OTP 4072 hai" to "4072",
            "Job 77102 band karne ka OTP: 5510" to "5510",
            "Order 66120 ka delivery code 9031 hai, Rs 450 cash dein" to "9031",
            "Flat 1203, visitor code 448120" to "448120",
            "Courier 55120 is at Tower 4. Share PIN 7702 to receive it." to "7702",
        )

    @Test
    fun `messages with other numbers and no code`() =
        assertCodes(
            "Work order 66102 closed. Rate the technician." to "",
            "Employee code 44120 has been added to payroll" to "",
            "Your vehicle code 8812 is updated" to "",
            "Model code 55120 is back in stock" to "",
            "Batch code 20261 expires in 2027" to "",
            "OTP verification pending. Visit House 12, Sector 5, Noida 201301" to "",
            "Do not share this code. Avl balance 45210" to "",
            "We will never ask for your PIN. Reference 667120" to "",
            "Never share OTP or your card PIN. Established 1998" to "",
            "Meeting room code is with reception, ext 4410" to "",
            "Big offer: code 5000 subscribers win prizes" to "",
            "Your member code 77120 earns double points this sale" to "",
            "आपका कर्मचारी कोड 55120 दर्ज हो गया है" to "",
            "Agent code 33019 will visit on 12 Jan 2027" to "",
            "Station code 4410, platform 2" to "",
        )
}
