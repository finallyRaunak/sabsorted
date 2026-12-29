// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** More made-up messages: thirty with a code and twenty without one. */
class CodeWordingTest {
    @Test
    fun `messages with a code`() =
        assertCodes(
            "Demo Bank: OTP 663201 authorises your payment of INR 899.00 to Fuel Stop." to "663201",
            "Use OTP 140982 to link your mobile with PennyPouch. Valid for 3 minutes." to "140982",
            "918273 is your ThreadLoom OTP. Order 77120 will ship after confirmation." to "918273",
            "Your MediNest verification code is 5520. Appointment on 12-01-2027 at 10:30 AM." to "5520",
            "Courier at your door? Tell him delivery OTP 8042. Shipment 99120 by ParcelPigeon." to "8042",
            "Your cab is 3 min away. OTP 7719. Car DL 8C AF 4021." to "7719",
            "Login attempt on WorkWave. Code: 330184. Ignore if this was not you." to "330184",
            "Enter 55091 to activate your CineNook gift card." to "55091",
            "Your security code for Demo Wallet is 204 816." to "204816",
            "KartKing: share passcode 1906 with the installer, job number 45012." to "1906",
            "OTP 447120 for adding Ravi as payee. Daily limit Rs 50,000. Demo Bank 1800 200 3000" to "447120",
            "Your password reset OTP: 601144\nIt is valid till 18:45." to "601144",
            "Dear user, use 7781 as one time password to view your statement for Nov 2026." to "7781",
            "Never share it: 390122 is the OTP for your KYC update." to "390122",
            "SwiftDrop pickup code 2741 for locker 14, Tower B." to "2741",
            "आपका लॉगिन ओटीपी ५५२९ है, कृपया किसी से साझा न करें।" to "5529",
            "डेमो वॉलेट में भुगतान के लिए 881204 ओटीपी दर्ज करें" to "881204",
            "डिलीवरी पिन 6630 डिलीवरी एजेंट को बताएं" to "6630",
            "आपका सत्यापन कोड: 7012" to "7012",
            "आपका ओटीपी है 4096। 5 मिनट तक वैध।" to "4096",
            "कूरियर लेते समय ओटीपी 3184 बताएं, पार्सल 55012" to "3184",
            "खाता खोलने के लिए कोड 927415 डालें" to "927415",
            "Aapka Demo Bank OTP 118822 hai, kisi ko mat batayein." to "118822",
            "Ride start karne ke liye OTP 6402 driver ko batayein" to "6402",
            "Aapke order ka delivery code hai 5093" to "5093",
            "PennyPouch mein login ke liye 804417 daalein. Yeh OTP 10 minute tak valid hai." to "804417",
            "Parcel 66120 lene ke liye OTP 9925 dein" to "9925",
            "Apna OTP 3306 share karein sirf delivery boy ke saath" to "3306",
            "OTP for booking #88120 is 450917" to "450917",
        )

    @Test
    fun `messages without a code`() =
        assertCodes(
            "Your OTP request limit is over. Try after 24 hours." to "",
            "OTP sent to mobile ending 4417. Check your inbox." to "",
            "Link your PAN to keep getting OTP. Visit branch 0042 before 31-12-2026." to "",
            "Set a new PIN at any of our 5500 ATMs." to "",
            "Your password was changed on 10-11-2026 at 14:30. Call 14448 if not you." to "",
            "Invoice 448120 for Rs 2,300 is ready. Use it for your records." to "",
            "Your PNR 4421889907 is confirmed, coach B2 seat 41. Share with family." to "",
            "Recharge of Rs 239 successful. Txn ID 8812044. Enjoy!" to "",
            "Get flat 40% off. Coupon code 2026 valid today." to "",
            "Big sale! Enter code 7788 and win a scooter." to "",
            "Ticket 55120 raised. Our engineer will visit flat 302." to "",
            "Society maintenance of Rs 3500 is due for Flat 1104." to "",
            "पिन कोड 560001 पर डिलीवरी उपलब्ध है" to "",
            "आपका ऑर्डर नंबर 55120 भेज दिया गया है" to "",
            "ओटीपी किसी को न बताएं। बैंक 14448 पर कॉल करें।" to "",
            "Kabhi bhi OTP share na karein. Helpline 1930" to "",
            "Aapka complaint number 77812 register ho gaya hai" to "",
            "Kal 1500 baje milte hain, gate ka code bhool gaya" to "",
            "Meter reading 48213 units recorded. Bill follows." to "",
        )

    // What the rules give today, though a reader would say otherwise.
    @Test
    fun `known limits of the rules`() =
        assertCodes(
            // `codes are` is no direct form, and the message has no use word.
            "Your codes are 1180 and 2291 for the two lockers." to "",
            // A strong word and a number in the next sentence: the number is taken for the code.
            "Demo Bank never calls for OTP. Branch timings 1000 to 1600." to "1000",
        )
}
