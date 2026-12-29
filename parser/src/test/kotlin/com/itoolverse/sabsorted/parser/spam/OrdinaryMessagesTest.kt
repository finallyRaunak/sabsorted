// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Made-up ordinary messages about the things that scams talk about. None may match a pattern. */
class OrdinaryMessagesTest {
    @Test
    fun `no ordinary message matches a pattern`() {
        val hit = ORDINARY.filter { (_, body) -> patternOf(body) != null }.map { it.first }
        assertEquals(emptyList<String>(), hit)
    }

    private companion object {
        val ORDINARY =
            listOf(
                "kyc-en-1" to
                    "Nila Bank: it is time to renew your KYC. Visit any branch with your ID before 31 Jan. " +
                    "Help: ${phoneSender(
                        n = 1,
                    )}",
                "kyc-en-2" to
                    "Your KYC is complete. No further action is needed. Queries: ${phoneSender(n = 1)}",
                "kyc-en-3" to
                    "Nila Bank never blocks your account over SMS links. Do not share your OTP with callers. " +
                    "Helpline ${phoneSender(
                        n = 1,
                    )}",
                "kyc-en-4" to
                    "As requested, your card has been blocked. A new card reaches you in 7 days. Call ${phoneSender(
                        n = 1,
                    )}",
                "kyc-hi-1" to
                    "निला बैंक: आपका केवाईसी अपडेट हो गया है। जानकारी के लिए ${phoneSender(n = 1)} पर कॉल करें।",
                "kyc-hi-2" to
                    "अपना केवाईसी अपडेट कराने के लिए शाखा आएं। आपका खाता चालू है। https://nila-bank.example/help",
                "kyc-hl-1" to
                    "Aapka KYC update ho gaya hai, ab koi dikkat nahi. Branch: ${phoneSender(n = 1)}",
                "kyc-hl-2" to
                    "Aapka account khul gaya hai. Passbook branch se le lijiye. ${phoneSender(n = 1)}",
                "kyc-en-5" to
                    "If you lose your card, call us at once so it can be stopped. ${phoneSender(n = 1)}",
                "kyc-en-6" to
                    "Your account is active again and is no longer on hold. Details: https://nila-bank.example/help",
                "power-en-1" to
                    "Electricity bill of Rs 1,240 for March is ready. Pay by 12 April: https://nila-bank.example/help",
                "power-en-2" to
                    "Power supply will be off on Sunday 9-12 for line repair. Call ${phoneSender(n = 1)}",
                "power-en-3" to
                    "We received your electricity payment of Rs 900. Thank you. Queries ${phoneSender(n = 1)}",
                "power-hi-1" to
                    "बिजली का बिल 850 रुपये है। अंतिम तारीख 10 मार्च। भुगतान: https://nila-bank.example/help",
                "power-hi-2" to
                    "मरम्मत के कारण आज बिजली बंद रहेगी। शिकायत के लिए ${phoneSender(n = 1)}",
                "power-hl-1" to
                    "Bijli ka bill aa gaya hai, Rs 700. Online bhar sakte ho: https://nila-bank.example/help",
                "power-hl-2" to
                    "Bijli kal subah 2 ghante nahi aayegi, meter badlega. Call karein ${phoneSender(n = 1)}",
                "job-en-1" to
                    "Your interview is on Monday at 11. The role pays Rs 30,000 per month. Call ${phoneSender(n = 1)}",
                "job-en-2" to
                    "We offer work from home on Fridays for this post. Interview link: https://nila-bank.example/help",
                "job-en-3" to
                    "I earn Rs 500 a day at the new shop, part time. Call me ${phoneSender(n = 1)}",
                "job-hi-1" to
                    "आपका इंटरव्यू सोमवार को है। पता जानने के लिए ${phoneSender(n = 1)} पर कॉल करें।",
                "job-hl-1" to
                    "Interview kal 10 baje hai, part time ka kaam hai. Address ke liye call karo ${phoneSender(n = 1)}",
                "parcel-en-1" to
                    "Your parcel is delayed by one day. Track it here: https://dakiya.example/t/44",
                "parcel-en-2" to
                    "Dakiya Express: we could not reach you. Call ${phoneSender(
                        n = 1,
                    )} to fix a new time for your parcel.",
                "parcel-hi-1" to
                    "आपका पार्सल कल पहुंचेगा। डिलीवरी वाले का नंबर ${phoneSender(n = 1)}",
                "parcel-hl-1" to
                    "Parcel late hai bhai, gate pe aake le lo. ${phoneSender(n = 1)}",
                "loan-en-1" to
                    "Your loan statement for December is ready: https://nila-bank.example/help",
                "loan-en-2" to
                    "EMI of Rs 4,500 for your loan is due on 5 Feb. Ignore if paid. ${phoneSender(n = 1)}",
                "loan-en-3" to
                    "Your loan application is under review. We will call you from ${phoneSender(n = 1)}.",
                "loan-hi-1" to
                    "आपके लोन की किस्त 3,000 रुपये 7 तारीख को कटेगी। जानकारी ${phoneSender(n = 1)}",
                "loan-hl-1" to
                    "Loan ki kist jama ho gayi hai. Receipt yahan hai: https://nila-bank.example/help",
                "friend-en-1" to
                    "Can you lend me Rs 2,000 till Friday? My account is stuck. Call me ${phoneSender(n = 1)}",
                "friend-en-2" to
                    "You won the match! Claim your treat from me on Sunday. ${phoneSender(n = 1)}",
                "friend-hl-1" to
                    "Yaar 500 rupaye bhej de, mera card kaam nahi kar raha. ${phoneSender(n = 1)}",
                "friend-hi-1" to
                    "मेरा खाता अभी नहीं चल रहा, 1,000 रुपये भेज दो। ${phoneSender(n = 1)}",
                "family-en-1" to
                    "See the photos from the wedding: https://photos.example/a/1",
                "family-en-2" to
                    "Mum, your SIM is in my bag, not lost. Ring me on ${phoneSender(n = 1)}",
                "family-hl-1" to
                    "Ye recipe dekho, ghar baithe try karo: https://recipes.example/r",
                "family-hi-1" to
                    "यह वीडियो देखो, रोज़ योग करो: https://yoga.example/v",
                "school-en-1" to
                    "Green Hill School: annual day prizes! Your child has won a medal. Details " +
                    "https://nila-bank.example/help",
                "school-en-2" to
                    "School fee of Rs 3,200 is due. The ID card is blocked for library use until paid. Office " +
                    "${phoneSender(
                        n = 1,
                    )}",
                "school-hi-1" to
                    "विद्यालय सूचना: कल लकी ड्रा के कारण छुट्टी नहीं है। संपर्क ${phoneSender(n = 1)}",
                "school-hl-1" to
                    "School me kal PTM hai, fees pending bill ke saath aaiye. ${phoneSender(n = 1)}",
                "clinic-en-1" to
                    "Your reports are ready. Flat Rs 200 off on the next test, bookings open this week. Call " +
                    "${phoneSender(
                        n = 1,
                    )}",
                "clinic-en-2" to
                    "Dr Sen's clinic: the power cut moved your visit to 5 pm. Call ${phoneSender(n = 1)}",
                "clinic-hi-1" to
                    "क्लिनिक: आपकी रिपोर्ट तैयार है। ${phoneSender(n = 1)} पर कॉल करें।",
                "clinic-hl-1" to
                    "Clinic me daily check-up camp hai, Rs 100 fees. Call ${phoneSender(n = 1)}",
                "shop-en-1" to
                    "Flat 50% off at our salon. Booking open for the weekend, from Rs 299. Call ${phoneSender(n = 1)}",
                "shop-en-2" to
                    "Win or lose, join our chess night. Entry Rs 100. ${phoneSender(n = 1)}",
                "society-en-1" to
                    "Flat 204 maintenance of Rs 2,500 is pending. Pay here: https://nila-bank.example/help",
            )
    }
}
