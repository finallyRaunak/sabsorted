// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ScamPatternsTest {
    @Test
    fun `an account threat in English is found`() =
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "Your account will be blocked today. Update at https://nila.example/k",
            "Your KYC has expired. Call ${phoneSender(n = 1)}",
            "Your SIM is deactivated, call ${phoneSender(n = 1)}",
            "Your Nila Bank account is suspended: https://nila.example/k",
        )

    @Test
    fun `an account threat in Hindi and Hinglish is found`() =
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "आपका खाता आज बंद हो जाएगा। अपडेट करें: nila-bank.example/kyc",
            "आपका केवाईसी बंद होने वाला है, ${phoneSender(n = 1)} पर कॉल करें",
            "आपका खाता ब्लॉक कर दिया गया है ${phoneSender(n = 1)}",
            "Aapka khata band hone wala hai, call karein ${phoneSender(n = 1)}",
            "Aapki SIM aaj block ho jayegi, call karo ${phoneSender(n = 1)}",
        )

    @Test
    fun `a near miss of an account threat is left alone`() =
        noMatch(
            "Your account will be blocked today. Please visit the branch.",
            "The account will be blocked today. Call ${phoneSender(n = 1)}",
            "Your very old joint account is blocked. Call ${phoneSender(n = 1)}",
            "Your account is fine. The road is blocked. Call ${phoneSender(n = 1)}",
            "Your account was opened and after all of these many days it is blocked. Call ${phoneSender(n = 1)}",
            "As requested, your card is blocked. Call ${phoneSender(n = 1)}",
            "Your parcel has expired. Call ${phoneSender(n = 1)}",
            "Your card has expired. Call ${phoneSender(n = 1)}",
            "आपका खाता चालू है, सड़क बंद है। ${phoneSender(n = 1)}",
            "Aapka khata aaj se chalu hai. ${phoneSender(n = 1)}",
        )

    @Test
    fun `more than two words between the owner and the thing are too many`() =
        noMatch("Your Nila Bank savings account is suspended: https://nila.example/k")

    @Test
    fun `a power cut for an unpaid bill is found`() =
        matches(
            SpamFinding.POWER_CUT,
            "Electricity will be disconnected tonight, previous month bill not updated. Call ${phoneSender(n = 1)}",
            "Your power will be cut, bill unpaid: https://power.example/pay",
            "बिजली कनेक्शन आज रात कट जाएगा क्योंकि बिल जमा नहीं हुआ। ${phoneSender(n = 1)}",
            "आपकी बिजली काट दी जाएगी, बकाया भरें ${phoneSender(n = 1)}",
            "Aapki bijli aaj raat kat jayegi, bill jama nahi hua. Call ${phoneSender(n = 1)}",
        )

    @Test
    fun `a near miss of a power cut is left alone`() =
        noMatch(
            "Electricity will be off for line work. Call ${phoneSender(n = 1)}",
            "Electricity will be disconnected tonight for unpaid bills. Visit the office.",
            "Your water will be disconnected, bill unpaid. Call ${phoneSender(n = 1)}",
            "बिजली का बकाया बिल भर दें। ${phoneSender(n = 1)}",
            "Bijli ka bill jama nahi hua, bhar do. ${phoneSender(n = 1)}",
        )

    @Test
    fun `a prize with an amount and a claim or link is found`() =
        matches(
            SpamFinding.PRIZE,
            "You have won Rs 25,00,000 in the lottery. Claim today: call ${phoneSender(n = 41)}",
            "Lucky draw winner! Rs 1,000 for you, claim it: call ${phoneSender(n = 42)}",
            "Lucky draw: you are selected for Rs 5,000 https://draw.example/g",
            "आपने जीता ₹50,000 का इनाम। क्लेम करें https://draw.example/g",
            "Aapne jeeti Rs 10,000 ki lottery, claim karo ${phoneSender(n = 43)}",
            "लॉटरी के विजेता, आपने जीता ₹1,000 https://draw.example/g",
            "You are the winner of Rs 50,000. Claim now. https://draw.example/g",
        )

    @Test
    fun `a near miss of a prize is left alone`() =
        noMatch(
            "You won the bet, I owe you Rs 500!",
            "You have won a surprise. Claim it today.",
            "You have won Rs 500 at the office lucky draw.",
            "Your daughter won the Rs 500 quiz prize! Claim it at school.",
        )

    @Test
    fun `easy money is found`() =
        matches(
            SpamFinding.EASY_MONEY,
            "Earn Rs 3,000 daily from your phone. Join https://job.example/j",
            "Part time job, earn up to Rs 5000. Call ${phoneSender(n = 1)}",
            "घर बैठे रोज़ कमाएँ ₹5,000। https://job.example/j",
            "Ghar baithe Rs 2000 roz kamao, call karo ${phoneSender(n = 1)}",
        )

    @Test
    fun `a near miss of easy money is left alone`() =
        noMatch(
            "Team, work from home tomorrow. Join: https://meet.example/abc",
            "Earn Rs 3,000 daily from your phone.",
            "Earn good money daily, call ${phoneSender(n = 1)}",
            "Earn Rs 3,000 with us. Call ${phoneSender(n = 1)}",
            "I earn Rs 500 a day now. Call ${phoneSender(n = 1)}",
            "Now they earn Rs 500 per day. Call ${phoneSender(n = 1)}",
            "Earn one two three four five six seven Rs 500 daily. Call ${phoneSender(n = 1)}",
        )

    @Test
    fun `a link to an app file is found`() {
        matches(SpamFinding.APP_FILE, "Install https://files.example/bank.APK now")
        noMatch("Install https://files.example/bank.apk.html now", "The file bank.apk is on my laptop")
    }

    @Test
    fun `a denied threat is no threat`() {
        noMatch(
            "Your account is not blocked. Call ${phoneSender(n = 1)}",
            "Your card has not been blocked. Call ${phoneSender(n = 1)}",
            "Your SIM will never be deactivated. Call ${phoneSender(n = 1)}",
            "Your card isn't frozen. Call ${phoneSender(n = 1)}",
            "आपका खाता ब्लॉक नहीं हुआ है। ${phoneSender(n = 1)}",
            "Electricity will not be disconnected though the bill is unpaid. Call ${phoneSender(n = 1)}",
        )
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "Your account is not updated and is blocked. Call ${phoneSender(n = 1)}",
        )
    }

    @Test
    fun `each scam finding is stored with the scam reason`() {
        SpamFinding.entries.take(SCAM_PATTERNS.size).forEach {
            assertEquals(Reason.SPAM_SCAM_PATTERN, SpamHit(it).reason, it.name)
        }
    }

    @Test
    fun `a very long message is read`() {
        noMatch("your account ".repeat(400), "1".repeat(100_000), "earn ₹5 ".repeat(600))
    }
}
