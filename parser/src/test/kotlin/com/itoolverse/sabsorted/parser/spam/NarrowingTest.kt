// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What stops a pattern, so that ordinary talk about the same things stays in the inbox. */
class NarrowingTest {
    private val call = "Call ${phoneSender(n = 1)}"

    // Each word or phrase is added to a message that matches without it.
    private fun stops(
        finding: SpamFinding,
        scam: String,
        vararg extra: String,
    ) {
        assertEquals(finding, patternOf(scam), "without")
        extra.forEachIndexed { case, words -> assertEquals(null, patternOf("$scam $words"), "case $case") }
    }

    private val threat = "Your account is blocked. $call."
    private val earning = "Earn Rs 500 daily. $call."
    private val app = "Get https://files.example/a.apk now."
    private val game = "Play rummy, get a bonus. $call."
    private val questions = arrayOf("Why?", "kya hua", "क्या हुआ")
    private val speakers = arrayOf("I know.", "I'm here.", "Tell me.", "My turn.", "Maine dekha.", "मुझे बताना")
    private val family = arrayOf("Mum knows.", "Beta.", "Yaar.", "पापा", "Your child's.")
    private val local = arrayOf("School.", "Fees.", "Repair.", "मरम्मत", "Visit your branch.", "As per your request.")

    @Test
    fun `questions, speakers, family and local places stop a pattern`() {
        val all = arrayOf(*questions, *speakers, *family, *local)
        stops(SpamFinding.ACCOUNT_THREAT, threat, *all, "We know.")
        stops(SpamFinding.EASY_MONEY, earning, *all)
        stops(SpamFinding.BETTING, game, *all)
    }

    @Test
    fun `we stops only the patterns about threats and prizes`() {
        assertEquals(SpamFinding.BETTING, patternOf("We say play rummy, get a bonus. $call"))
    }

    @Test
    fun `every stop holds for a link to an app file, and the link stays suspicious`() {
        stops(SpamFinding.APP_FILE, app, *questions, *speakers, *family, *local, "We know.")
        assertEquals(setOf(Warning.SUSPICIOUS_LINK), warningsOf("$app For school fees."))
    }

    @Test
    fun `more local places stop a pattern`() {
        val places =
            arrayOf("Canteen.", "Menu.", "Office.", "Colony.", "Apartment.", "Mandir.", "Temple.", "Church.", "Masjid.")
        stops(SpamFinding.APP_FILE, app, *places)
        stops(SpamFinding.ACCOUNT_THREAT, threat, *places)
        stops(SpamFinding.BETTING, game, *places)
    }

    @Test
    fun `Hindi kinds of card may stand between the owner and the card`() {
        listOf("डेबिट", "क्रेडिट", "एटीएम", "बैंक", "पैन", "सिम", "आधार").forEachIndexed { case, kind ->
            assertEquals(SpamFinding.ACCOUNT_THREAT, patternOf("आपका $kind कार्ड ब्लॉक हो जाएगा। $call"), "case $case")
            assertEquals(SpamFinding.ACCOUNT_THREAT, patternOf("आपकी $kind कार्ड ब्लॉक होगी। $call"), "case $case")
        }
        noMatch("आपका जिम कार्ड ब्लॉक हो जाएगा। $call")
    }

    @Test
    fun `a card counts only near the owner word`() {
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "Your card is blocked. $call",
            "Your debit card is blocked. $call",
            "Your Nila credit card is blocked. $call",
            "Your SIM card is blocked. $call",
            "आपका कार्ड ब्लॉक हो गया है। $call",
            "आपका सिम ब्लॉक हो जाएगा। $call",
        )
        noMatch(
            "Your gym card is blocked. $call",
            "Your debit gold card is blocked. $call",
            "Your card payment is blocked. $call",
            "Your card machine is blocked. $call",
            "Your card holder is blocked. $call",
            "Your card reader is blocked. $call",
        )
    }

    @Test
    fun `the threat is now or to come`() {
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "Your account will get blocked. $call",
            "Your account is going to be blocked. $call",
            "Your account has been blocked. $call",
            "Your account gets blocked. $call",
            "Your account blocked today. $call",
            "Your KYC will expire soon. $call",
            "Your KYC has expired. $call",
        )
        noMatch(
            "Your account was blocked. $call",
            "Your accounts were blocked. $call",
            "Your account, blocked earlier. $call",
            "Your account is blocked, now active. $call",
            "Your account is blocked. It is active again. $call",
            "Your account, the old one, blocked. $call",
            "आपका खाता बंद हो गया था। $call",
        )
    }

    @Test
    fun `asking for a block or losing the card is no threat`() =
        noMatch(
            "To get your card blocked, $call",
            "Please have your card blocked. $call",
            "For getting your card blocked, $call",
            "If you lose your card it is blocked. $call",
            "If lost, your card is blocked. $call",
            "Card lost. Your card is blocked. $call",
            "Stolen phone, your SIM is blocked. $call",
        )

    @Test
    fun `a denial counts only when it is against the threat word`() {
        noMatch(
            "Your account will not be blocked. $call",
            "Your account is not yet blocked. $call",
            "Your account is not getting blocked. $call",
            "आपका खाता ब्लॉक नहीं हुआ। $call",
            "Aapka account block nahin hoga. $call",
        )
        matches(
            SpamFinding.ACCOUNT_THREAT,
            "Your account KYC not updated, blocked today. $call",
            "Your account is not verified and blocked. $call",
            "Your account is blocked नहीं तो $call",
            "Aapka account block ho jayega, nahi toh KYC karein. $call",
        )
    }

    @Test
    fun `a power cut must threaten the reader now`() {
        val notice = "Electricity will be disconnected, bill unpaid. $call."
        noMatch(notice)
        matches(
            SpamFinding.POWER_CUT,
            "Your $notice",
            "Dear consumer, $notice",
            "$notice Tonight.",
            "$notice At 9.30 pm.",
            "आज $notice",
        )
        noMatch(
            "Your $notice No disconnection now.",
            "Your $notice Planned.",
            "Your $notice In our lane.",
            "Your $notice Two flats.",
        )
    }

    @Test
    fun `a lottery needs a winning word and a prize needs a large amount`() =
        noMatch(
            "Lottery of Rs 5,000, claim it.",
            "लॉटरी ₹5,000 क्लेम",
            "You won Rs 999, claim it.",
            "Kisi ne Rs 1 crore ki lottery jeeti https://news.example/a",
        )

    @Test
    fun `betting needs a word that asks the reader to act`() {
        noMatch("Rummy bonus. $call", "Rummy win-back Rs 500, play. $call", "Casino, Rs 5 winner, join. $call")
        matches(SpamFinding.BETTING, "सट्टा बोनस खेलें $call", "Rummy bonus, deposit $call")
    }

    @Test
    fun `a loan needs an apply wording that is not denied`() =
        noMatch(
            "Instant loan https://loan.example/a",
            "Instant loan, apply now mat. $call",
            "Instant loan, never apply now. $call",
            "तुरंत लोन अभी अप्लाई मत करें $call",
        )

    @Test
    fun `a property sale stands in one short stretch`() =
        noMatch(
            "Plot work. Booking open, Rs 5 lakh. $call",
            "Plot of the man who has gone away, booking open Rs 5 lakh. $call",
            "Flat rate Rs 900, booking open. $call",
            "Booking open for the villa resort, Rs 5,000. $call",
            "Booking open for gas, plot 4, Rs 900. $call",
            "Booking open for the hall near plot 4, Rs 900. $call",
            "Booking open for hotel villa, Rs 900. $call",
        )

    @Test
    fun `talk of a lost card or asking for the block is no account threat`() {
        stops(
            SpamFinding.ACCOUNT_THREAT,
            threat,
            "खो गया",
            "खो गई",
            "खो गयी",
            "खो जाए",
            "गुम",
            "चोरी",
            "kho gaya",
            "kho gayi",
            "kho jaye",
            "gum",
            "chori",
            "ब्लॉक करवाएं",
            "ब्लॉक करवा लें",
            "ब्लॉक कराएं",
            "ब्लॉक करायें",
            "block karwa lijiye",
            "block karao",
        )
    }

    @Test
    fun `a denial may have currently, actually or going to be before the threat`() {
        noMatch(
            "Your account is not currently blocked. $call",
            "Your account is not actually blocked. $call",
            "Your account is not going to be blocked. $call",
        )
        matches(SpamFinding.ACCOUNT_THREAT, "Your account not updated, going to be blocked. $call")
    }

    @Test
    fun `talk of rent is no power cut`() {
        val cut = "Your electricity will be disconnected, bill unpaid. $call."
        val words =
            arrayOf("rent", "Landlord", "tenant", "किराया", "किराये", "मकान मालिक", "makan malik", "kiraya", "kiraye")
        stops(SpamFinding.POWER_CUT, cut, *words)
    }

    @Test
    fun `renting is no property sale`() {
        val sale = "2 BHK flats for sale Rs 45 lakh. $call."
        val words = arrayOf("rent", "For rent", "On rent", "किराया", "किराये", "kiraya", "kiraye", "lease")
        stops(SpamFinding.PROPERTY, sale, *words)
    }

    @Test
    fun `places of worship, groups and more local places stop a pattern`() {
        val places =
            "मंदिर मस्जिद गुरुद्वारा चर्च gurudwara भंडारा भंडारे mandal मंडल समिति samiti trust ngo garage auction hospital अस्पताल"
        stops(SpamFinding.ACCOUNT_THREAT, threat, *places.split(" ").toTypedArray())
    }

    @Test
    fun `interest and deposits are no easy money`() =
        stops(SpamFinding.EASY_MONEY, earning, "Interest.", "Deposit.", "ब्याज")

    @Test
    fun `a denied threat gives no warning`() =
        assertEquals(emptySet<Warning>(), warningsOf("Your account is not blocked."))

    @Test
    fun `a bank name between the owner and the account still warns`() {
        val mismatch = setOf(Warning.SENDER_MISMATCH)
        assertEquals(mismatch, warningsOf("आपका कॉपरकाइट बैंक खाता बंद होने वाला है।"))
        assertEquals(mismatch, warningsOf("Your Nila Bank account is blocked."))
        assertEquals(emptySet<Warning>(), warningsOf("Your very old Nila Bank account is blocked."))
    }

    @Test
    fun `an app file may carry a slash or a query`() =
        matches(SpamFinding.APP_FILE, "See https://a.example/card.apk/", "See https://a.example/card.apk?x=1")
}
