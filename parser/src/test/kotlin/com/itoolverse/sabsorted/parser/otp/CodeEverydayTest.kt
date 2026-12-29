// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import org.junit.jupiter.api.Test

/** Made-up messages in the most ordinary wordings of banks, wallets, shops, rides and deliveries. */
class CodeEverydayTest {
    @Test
    fun `a code beside another number`() =
        assertCodes(
            "OTP is 614203 for Rs. 1,250.00 at Demo Mart on card XX3345. Do not share OTP." to "614203",
            "614203 is your OTP for payment of INR 999 on card ending 3345. Valid for 10 min." to "614203",
            "Your OTP for transaction on card ending 3345 is 550718. Call 18001234567 if not done by you." to "550718",
            "Use OTP 220945 to log in to NetBanking. User ID 88341" to "220945",
            "Dear Customer, 731902 is your OTP for mobile banking. Ref 2048813" to "731902",
            "OTP to add beneficiary ASHA A/c XX9921 is 118274. -Demo Bank" to "118274",
            "Your PennyPouch OTP is 4471. Wallet balance: 2500" to "4471",
            "908213 is the OTP to send Rs 2,000 from your wallet to 5550012345." to "908213",
            "ZippyBasket: 5521 is your OTP for order #771203." to "5521",
            "Your OTP for order 771203 is 5521. Share it only at delivery." to "5521",
            "KartKing delivery OTP: 8820. Order value: 1450" to "8820",
            "Your order is out for delivery. OTP 3310. Agent: Ravi 9876501234" to "3310",
            "Your ride OTP is 6071. Cab no KA 01 AB 4421" to "6071",
            "Demo Cabs: share OTP 6071 to start your trip 902211" to "6071",
            "Trip 902211 confirmed, OTP 6071, fare Rs 245" to "6071",
            "4410 is your start OTP. Driver arriving in 3 min, car 4421" to "4410",
            "Your parcel 66201 will arrive today. Delivery code 9043" to "9043",
            "Use code 773120 to verify your PennyPouch account. Support: 14448" to "773120",
            "Demo Gas: your DAC is 5012 for refill booking 66120" to "5012",
            "SwiftDrop: pickup OTP is 2290 for AWB 55120998" to "2290",
            "आपका ओटीपी 614203 है, राशि Rs 500, बैलेंस: 12000" to "614203",
            "614203 आपका ओटीपी है। ऑर्डर 771203 के लिए" to "614203",
            "ऑर्डर 771203 की डिलीवरी के लिए ओटीपी 5521 बताएं" to "5521",
            "आपके ट्रिप 902211 का ओटीपी: 6071" to "6071",
            "भुगतान के लिए ओटीपी है 220945, खाता XX3345" to "220945",
            "Aapka OTP 614203 hai Rs 500 ke transaction ke liye. Card XX3345" to "614203",
            "Order 771203 ke liye delivery OTP 5521 hai" to "5521",
            "Ride start karne ke liye OTP 6071 batayein. Cab 4421" to "6071",
            "Aapke wallet ka OTP hai 4471, balance 2500 hai" to "4471",
            "5521 aapka OTP hai, order 771203 lene ke liye" to "5521",
        )

    @Test
    fun `a code on its own`() =
        assertCodes(
            "Your OTP is 208817." to "208817",
            "208817 is your Demo Bank OTP. Please do not share it with anyone." to "208817",
            "Login OTP for ZippyBasket: 5520" to "5520",
            "<#> Use 339014 as your verification code for MunchMitra." to "339014",
            "Enter 7712 as OTP to complete your signup." to "7712",
            "Your one time password is 662301 and is valid for 5 mins." to "662301",
            "PennyPouch verification code: 120954" to "120954",
            "Hi! 4471 is your code to sign in." to "4471",
            "Your CineNook login code is 8842" to "8842",
            "OTP generated: 551209" to "551209",
            "आपका ओटीपी 208817 है।" to "208817",
            "लॉगिन ओटीपी: 5520" to "5520",
            "208817 आपका सत्यापन कोड है" to "208817",
            "कृपया 7712 ओटीपी दर्ज करें" to "7712",
            "Aapka OTP 208817 hai" to "208817",
            "Login karne ke liye OTP 5520 daalein" to "5520",
            "208817 hai aapka verification code" to "208817",
            "OTP: 208817. Kisi ko na batayein" to "208817",
            "Apna OTP 662301 yahan daalein" to "662301",
            "Verification code\n339014" to "339014",
        )

    @Test
    fun `no code`() =
        assertCodes(
            "Rs 500 debited from A/c XX3345. Avl bal Rs 12,000. Never share OTP." to "",
            "Your OTP has expired. Please request a new one." to "",
            "Never share your OTP or PIN. Demo Bank, Mumbai 400001" to "",
            "Order 771203 delivered. OTP verified successfully." to "",
            "Your KYC is pending. Do not share OTP with callers. Helpline 14448" to "",
            "Recharge of Rs 299 successful for 5550012345. Order ID 88120" to "",
            "Your trip 902211 has ended. Fare Rs 245." to "",
            "Get 20% off with code SAVE20 on orders above 999" to "",
            "Your complaint 55120 is closed. Thank you." to "",
            "PIN changed successfully for card ending 3345 on 10-11-2026." to "",
            "Password reset successful. If not you, call 18001234567." to "",
            "Demo Bank will never ask for your OTP, CVV or PIN." to "",
            "आपके खाते से Rs 500 कटे। ओटीपी किसी को न बताएं।" to "",
            "आपका ऑर्डर 771203 डिलीवर हो गया है" to "",
            "पासवर्ड बदल दिया गया है। सहायता 14448" to "",
            "Aapka order 771203 deliver ho gaya hai. Rate karein." to "",
            "Kisi ko bhi apna OTP na batayein. Demo Bank 2026" to "",
            "Aapka wallet balance 2500 hai" to "",
            "Seat 4421 confirmed. Show this SMS at the gate." to "",
        )

    // What the rules give today, though a reader would say otherwise.
    @Test
    fun `a count in the sentence of a strong word is taken for the code`() =
        assertCodes(
            "OTP-based login is now live for 25000 merchants" to "25000",
        )
}
