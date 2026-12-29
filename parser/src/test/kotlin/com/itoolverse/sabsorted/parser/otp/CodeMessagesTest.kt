// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** Made-up messages in the wording of banks, shops, wallets, rides and deliveries. */
class CodeMessagesTest {
    @Test
    fun `bank and card messages`() =
        assertCodes(
            "482915 is the OTP for your transaction of INR 2,499.00 at Kartly with card ending 4321. " +
                "Valid for 10 mins. Do not share it with anyone." to "482915",
            "Dear Customer, OTP for fund transfer of Rs.15,000 from A/c XX2041 to Asha is 730415. " +
                "Never share OTP. -Demo Bank" to "730415",
            "Use OTP 91827364 to add payee in NetBanking. Demo Bank never asks for OTP on call." to "91827364",
            "Your one time password for UPI PIN reset on Demo Bank is 551200. Call 18002004821 if not you." to "551200",
            "Txn of Rs 799 on card XX9012 at CineNook. Enter 204876 to complete. This OTP expires in 3 minutes." to
                "204876",
        )

    @Test
    fun `shop, wallet and app messages`() =
        assertCodes(
            "<#> 5732 is your ZippyBasket login OTP. kQ9xT2mLp4a" to "5732",
            "Welcome to PennyPouch! Your verification code is 662019." to "662019",
            "Your WorkWave security code: 40217736. Don't share this code." to "40217736",
            "Enter 8841 to sign in to MunchMitra. Ignore if not requested." to "8841",
            "OTP: 3098 to verify your mobile number on ThreadLoom" to "3098",
            "Hi Ravi, 910245 is your passcode for MediNest." to "910245",
        )

    @Test
    fun `ride and delivery messages`() =
        assertCodes(
            "Your ride is arriving. Share start PIN 6204 with driver Imran (DL 01 AB 1234)." to "6204",
            "Delivery code 7741 for order #88213. Share only with our delivery partner." to "7741",
            "ParcelPigeon: your parcel is out for delivery. OTP 2290. Track at https://pp.example/t/5566" to "2290",
            "Order ID 5521904: share delivery OTP 4417 after checking the package." to "4417",
        )

    @Test
    fun `Hindi messages`() =
        assertCodes(
            "डेमो बैंक: आपके लेनदेन के लिए ओटीपी 648213 है। इसे किसी के साथ साझा न करें।" to "648213",
            "५५२०१८ आपका लॉगिन कोड है।" to "552018",
            "आपका डिलीवरी कोड 9034 है, डिलीवरी एजेंट को बताएं।" to "9034",
            "वन टाइम पासवर्ड: 118276। १५ मिनट के लिए मान्य।" to "118276",
            "सुरक्षा के लिए अपना ओटीपी और पिन किसी को न बताएं। हेल्पलाइन 14448" to "",
            "पंजीकरण के लिए सत्यापन कोड ४४१९०२ दर्ज करें" to "441902",
        )

    @Test
    fun `Hinglish messages`() =
        assertCodes(
            "Aapka PennyPouch login OTP hai 334190. Kisi ke saath share na karein." to "334190",
            "Payment complete karne ke liye OTP 771204 daalein. 5 minute tak valid." to "771204",
            "verify karne ke liye 5190 daalein" to "5190",
            "Ride shuru karne ke liye driver ko PIN 2381 batayein" to "2381",
            "Apna OTP kisi ko mat batayein. Bank kabhi OTP nahi maangta." to "",
        )

    @Test
    fun `a number that only stands near is left out`() =
        assertCodes(
            "4417 is the one time password for your request. -Demo Bank 2026" to "4417",
            "Your OTP is 482915. Do not share. Kartly, Pune 411001" to "482915",
            "Your end OTP is 4417. Helpline: 14448" to "4417",
        )

    @Test
    fun `further direct forms`() =
        assertCodes(
            "Your delivery PIN is with us. Delivery PIN 4821" to "4821",
            "Pickup password: 4821" to "4821",
            "पिकअप ओटीपी 4821" to "4821",
            "Your UPI registration code: 771230" to "771230",
            "आपका पंजीकरण कोड: 331209" to "331209",
            "Entry code: 4821" to "4821",
            "Gate code is 4821" to "4821",
            "Use 6625 to start your ride" to "6625",
            "Enter 6625 to unlock the locker" to "6625",
            "Use 6625 to pay and win a prize" to "",
            "Use code 9999 before 31 Dec and win" to "",
            "Sale entry code: 4821" to "",
            "QR code 4821 printed on the box" to "",
            "Dress code 2000 onwards" to "",
            "वाउचर पिन कोड: 331209" to "",
            "प्रोमो कोड 4821" to "",
        )

    @Test
    fun `ordinary talk and other numbers give no code`() =
        assertCodes(
            "Flat number 4021, gate code is with the guard" to "",
            "Your complaint 55821 is registered. We will call you within 2 days." to "",
            "Recharge of Rs 299 done for 5550012345. Validity 28 days." to "",
            "Use code SAVE50 and get 50% off on orders above Rs 499" to "",
        )
}
