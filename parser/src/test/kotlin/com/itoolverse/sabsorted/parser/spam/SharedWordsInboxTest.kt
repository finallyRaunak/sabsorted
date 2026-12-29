// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Messages of shops, neighbours and relatives that share their words with scams. None is one. */
class SharedWordsInboxTest {
    private val call = phoneSender(n = 1)
    private val link = "nila.example/a"

    @Test
    fun `a khata or a wallet with no link and no papers is no account threat`() {
        noMatch(
            "Aapka khata band kar diya jayega agar is mahine paise nahi diye. Ramesh Store $call",
            "Aapka khata band kar diya jayega, Sharma Kirana. $call",
            "Aapke bete ka school me khata band kar diya jayega $call",
            "Apka dairy account band ho jayega, payment kar dijiye. $call",
            "Aapke khate me Rs 900 ho gaye hain, aaj nahi diye to udhaar band kar di jayegi $call",
            "Aapke khate band ho jayenge agar form jama nahi kiya, bank wale bol rahe the $call",
            "आपके खाते बंद हो जाएंगे, पासबुक लेकर बैंक आ जाइए। $call",
            "आपका अकाउंट बंद हो जाएगा अगर आधार लिंक नहीं किया, बैंक मित्र $call",
            "Apka wallet block ho gaya hai, auto wale ko bol do $call",
        )
    }

    @Test
    fun `money still owed stops an account threat, link or not`() {
        noMatch(
            "आपका खाता बंद हो जाएगा, बाकी पैसे भर दें https://pay.example/u",
            "Aapka wallet band ho jayega, baaki Rs 200 yahan bharo https://pay.example/u",
            "Apka khata band kar diya jayega, hisab clear karein https://pay.example/u",
            "आपके खाते में बकाया है, दुकान बंद कर रहे हैं $call",
            "Apke account se linked SIM band ho jayegi agar recharge nahi kiya. Recharge wala $call",
            "Aapke ATM card band ho jayenge 31 tarikh se, naya card branch se le lo. Guard $call",
        )
    }

    @Test
    fun `a power cut with no hour of the night is a neighbour talking`() {
        noMatch(
            "Aapke ghar ki light kat jayegi, bill jama nahin hua. Padosi Verma $call",
            "Apka bijli bill bakaya hai, light cut ho jayegi, bhar dijiye. Padosi $call",
            "आपके यहाँ का बिजली बिल जमा नही हुआ, लाइट कट हो जाएगी, देख लीजिए। $call",
            "Apke flat ki bijli katega agar maintenance bakaya raha. Secretary $call",
        )
    }

    @Test
    fun `a daily rate is no offer of easy money`() {
        noMatch(
            "Drivers get Rs 2500 per day for wedding season duty. Contact $call",
            "Sir catering staff get Rs 2000 a day plus food, interested? $call",
            "Get Rs 2000 daily allowance for election duty. Block office $call",
            "Senior citizens get Rs 5000 per day health cover under the new plan. LIC agent $call",
            "Book the banquet and get Rs 5000 per day off. $call",
            "Mason rates: labour get Rs 2200 per day this month. Contractor $call",
        )
    }

    @Test
    fun `a sum in lakh claims no prize and sells no plot`() {
        noMatch(
            "आपके प्लॉट की किस्त 2 लाख बाकी है, बुकिंग शुरू होने से पहले जमा करें। $call",
            "गाँव में नए प्लॉट की बुकिंग शुरू है क्या, ताऊजी 5 लाख तक देख रहे हैं $call",
            "Plot booking chalu hai, tau ji ne 5 lakh diya tha, receipt le lena. $call",
            "Lucky draw vijeta: शर्मा जी को 1 लाख का इनाम, फोटो https://photo.example/v",
            "लकी ड्रॉ में पड़ोस के गुप्ता जी विजेता रहे, 2 लाख की कार मिली। फोटो https://photo.example/v",
            "You are the winner of our lane cricket, 1 lakh claps! Claim your trophy. $call",
        )
    }

    @Test
    fun `advice about a loan is no advert for one`() {
        noMatch(
            "Instant loan lene se pehle soch lo, apply karo mat. $call",
            "Turant loan wale call karte hain, apply karo ya nahi, aap batao https://x.example/a",
        )
    }

    @Test
    fun `a khata at a shop gets no warning without a link`() {
        listOf(
            "Aapka khata band kar diya jayega agar is mahine paise nahi diye. Ramesh Store $call",
            "Aapka khata band kar diya jayega, Sharma Kirana. $call",
            "Aapke bete ka school me khata band kar diya jayega $call",
            "Apka dairy account band ho jayega, payment kar dijiye. $call",
            "Aapke khate me Rs 900 ho gaye hain, aaj nahi diye to udhaar band kar di jayegi $call",
            "Aapke khate band ho jayenge agar form jama nahi kiya, bank wale bol rahe the $call",
            "आपके खाते बंद हो जाएंगे, पासबुक लेकर बैंक आ जाइए। $call",
            "आपका अकाउंट बंद हो जाएगा अगर आधार लिंक नहीं किया, बैंक मित्र $call",
            "Apka wallet block ho gaya hai, auto wale ko bol do $call",
        ).forEachIndexed { case, body -> assertEquals(emptySet<Warning>(), warningsOf(body), "case $case") }
    }

    @Test
    fun `winning, earning and borrowing among people who know each other`() {
        noMatch(
            "You're the winner of the bake sale draw, come claim your Rs 1500 hamper. $call",
            "Aap winner ho antakshari ke, Rs 1100 ka lifafa claim kar lo. $call",
            "आप विजेता घोषित हुए हैं रंगोली में, ₹1100 का इनाम ले जाइए, क्लेम काउंटर खुला है। $call",
            "लकी ड्रॉ में शर्मा जी ने ₹5000 जीते, फ़ोटो $link",
            "लकी ड्रॉ वाले ₹2000 के कूपन पर विजेता का नाम लिखा है, देखो $link",
            "घर बैठे रोज़ 300 रुपये कमायें महिलाएं, समूह की बैठक में आइए। $call",
            "Har din Rs 300 kamaye jaate hain dairy se, mama ji ne bataya $call",
            "प्रतिदिन ₹350 कमाइए, नरेगा में काम खुला है, सरपंच $call",
            "पार्ट टाइम ट्यूशन पढ़ाकर ₹3000 कमाओ, भतीजी के लिए पूछा था $call",
            "Part time drivers get Rs 2500 per day for wedding duty. Contact $call",
            "Work from home staff get Rs 2000 a day off per month rules, call HR desk $call",
            "इंस्टेंट लोन के लिए बैंक में आकर अप्लाई करें, लोन मिलेगा सही ब्याज पर, क्लर्क $call",
            "Instant loan chahiye tha na tumko, bank se apply karo, ye app se nahi. $call",
            "Loan milega sasta cooperative se, instant loan wale chhodo, wahan apply karo $call",
        )
    }
}
