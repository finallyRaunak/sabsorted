// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Made-up ordinary messages from a number that is not saved. None may match a pattern. */
class UnsavedMessagesTest {
    @Test
    fun `no ordinary message about accounts matches a pattern`() {
        val hit = ACCOUNTS.filter { (_, body) -> patternOf(body) != null }.map { it.first }
        assertEquals(emptyList<String>(), hit)
    }

    @Test
    fun `no ordinary message about power matches a pattern`() {
        val hit = POWER.filter { (_, body) -> patternOf(body) != null }.map { it.first }
        assertEquals(emptyList<String>(), hit)
    }

    // A link to an app file is stopped only by a question, a speaker or family talk, so a canteen's
    // menu app from a number that is not saved still matches.
    @Test
    fun `no other ordinary message matches a pattern but the one with an app file`() {
        val hit = OTHERS.filter { (_, body) -> patternOf(body) != null }.map { it.first }
        assertEquals(listOf("oth-08"), hit)
    }

    private companion object {
        val ACCOUNTS =
            listOf(
                "acc-01" to
                    "Your account is now active. Call ${phoneSender(n = 500)} for the passbook.",
                "acc-02" to
                    "Your KYC is pending since last year, bring two photos to the branch. " +
                    "${phoneSender(n = 501)}",
                "acc-03" to
                    "Good news, your card is dispatched and will reach by Monday. Track at " +
                    "https://post.example/t",
                "acc-04" to
                    "Your SIM is ready for pickup at the counter. Ring ${phoneSender(n = 502)}",
                "acc-05" to
                    "Aapka khata khul gaya hai, passbook le jaiye. ${phoneSender(n = 503)}",
                "acc-06" to
                    "आपका कार्ड तैयार है, शाखा से ले लें। ${phoneSender(n = 504)}",
                "acc-07" to
                    "Your wallet is with the watchman, collect it from the gate. ${phoneSender(n = 505)}",
                "acc-08" to
                    "Your membership card expired in June, a new one is free. ${phoneSender(n = 506)}",
                "acc-09" to
                    "Your account was suspended last week by mistake and works again. ${phoneSender(n = 507)}",
                "acc-10" to
                    "Your card will not be blocked, just change the address when convenient. " +
                    "${phoneSender(n = 508)}",
                "acc-11" to
                    "आपका सिम बंद नहीं होगा, बस फ़ॉर्म जमा कर दें। ${phoneSender(n = 509)}",
                "acc-12" to
                    "Your locker key card can be collected after 4 pm. ${phoneSender(n = 510)}",
                "acc-13" to
                    "If your card is stolen, have it blocked through the helpline ${phoneSender(n = 511)}",
                "acc-14" to
                    "Your new debit card has a chip, the old one stops working after you use it. " +
                    "${phoneSender(n = 512)}",
                "acc-15" to
                    "Your account statement for the year is attached: https://nila.example/s",
                "acc-16" to
                    "Aapki KYC ho gayi, ab account band nahi hoga. ${phoneSender(n = 513)}",
                "acc-17" to
                    "Your travel card has 40 rupees left, top up at any counter. ${phoneSender(n = 514)}",
                "acc-18" to
                    "We never send links to say your account is blocked. Report such calls on " +
                    "${phoneSender(n = 515)}",
                "acc-19" to
                    "Your demat account opening form is with Ravi, sign it today. ${phoneSender(n = 516)}",
                "acc-20" to
                    "Your card reader is blocked with dust, the technician comes at 5. " +
                    "${phoneSender(n = 517)}",
            )

        val POWER =
            listOf(
                "pow-01" to
                    "Electricity bill not paid yet? Disconnection starts next week. ${phoneSender(n = 518)}",
                "pow-02" to
                    "Planned power cut today 2 to 4, no disconnection for unpaid bills this month. " +
                    "${phoneSender(n = 519)}",
                "pow-03" to
                    "Electricity will be off today for cable work. ${phoneSender(n = 520)}",
                "pow-04" to
                    "Your electricity bill of Rs 900 is generated, pay by the 20th: https://power.example/b",
                "pow-05" to
                    "Power cut in our lane again, the pending bill is not the reason. ${phoneSender(n = 521)}",
                "pow-06" to
                    "I got a message that electricity will be disconnected for the unpaid bill, is it real? " +
                    "${phoneSender(n = 522)}",
                "pow-07" to
                    "Papa, bijli bill jama nahi hua, aaj line kat jayegi. ${phoneSender(n = 523)}",
                "pow-08" to
                    "मेरा बिजली बिल जमा नहीं हुआ, आज कनेक्शन कट जाएगा। ${phoneSender(n = 524)}",
                "pow-09" to
                    "Society notice: electricity of flats with unpaid maintenance will be disconnected " +
                    "today. ${phoneSender(n = 525)}",
                "pow-10" to
                    "School fees are unpaid, so the hostel power will be cut tonight. ${phoneSender(n = 526)}",
                "pow-11" to
                    "Your electricity meter will be changed today, the old one is disconnected for 10 " +
                    "minutes. ${phoneSender(n = 527)}",
                "pow-12" to
                    "आज बिजली मरम्मत के लिए बंद रहेगी, बकाया बिल काउंटर खुला है। ${phoneSender(n = 528)}",
                "pow-13" to
                    "Electricity office says disconnection for unpaid bills is stopped during the festival. " +
                    "${phoneSender(n = 529)}",
                "pow-14" to
                    "Bijli wale aaye the, kya tumne pending bill bhara? ${phoneSender(n = 530)}",
                "pow-15" to
                    "Your power will not be cut, the payment reached us. ${phoneSender(n = 531)}",
                "pow-16" to
                    "Power bank order is not paid, your delivery is cancelled today. ${phoneSender(n = 532)}",
                "pow-17" to
                    "Electricity disconnection is only for bills unpaid over 3 months, yours is clear. " +
                    "${phoneSender(n = 533)}",
                "pow-18" to
                    "The electrician disconnected the old line today, my bill is still not updated. " +
                    "${phoneSender(n = 534)}",
                "pow-19" to
                    "Two flats have a pending bill and their power will be cut today. ${phoneSender(n = 535)}",
                "pow-20" to
                    "Your electricity connection application is not updated, visit your branch of the board. " +
                    "${phoneSender(n = 536)}",
            )

        val OTHERS =
            listOf(
                "oth-01" to
                    "You won the toss! Claim your batting slot, Rs 1500 match fee waived. " +
                    "https://cricket.example/m",
                "oth-02" to
                    "Lucky draw at the temple fair on Sunday, prizes worth Rs 5000. ${phoneSender(n = 537)}",
                "oth-03" to
                    "Our team selected for the lottery of stall places, rent Rs 2000. ${phoneSender(n = 538)}",
                "oth-04" to
                    "Winner of the rangoli contest gets Rs 1100, submit photos at https://fair.example/r",
                "oth-05" to
                    "You can earn Rs 200 a day by selling your old newspapers to me. ${phoneSender(n = 539)}",
                "oth-06" to
                    "Rider job: daily shifts, weekly pay, bring licence. ${phoneSender(n = 540)}",
                "oth-07" to
                    "Kids can earn stars daily, Rs 10 a star, says their teacher. ${phoneSender(n = 541)}",
                "oth-08" to
                    "Download the menu app for the canteen: https://canteen.example/menu.apk",
                "oth-09" to
                    "Rummy is banned in the office, do not download it. Questions to HR " +
                    "${phoneSender(n = 542)}",
                "oth-10" to
                    "Join the chess and carrom evening, winner takes a trophy. ${phoneSender(n = 543)}",
                "oth-11" to
                    "Satta bazar street is closed, join the walk from gate 2. ${phoneSender(n = 544)}",
                "oth-12" to
                    "Casino night theme party, register by Friday, dress code black. ${phoneSender(n = 545)}",
                "oth-13" to
                    "Beware: instant loan offers that say apply now are frauds. ${phoneSender(n = 546)}",
                "oth-14" to
                    "Do not apply now for any instant loan link sent to you. ${phoneSender(n = 547)}",
                "oth-15" to
                    "Your pre-approved loan was cancelled as you wished, nothing to apply. " +
                    "${phoneSender(n = 548)}",
                "oth-16" to
                    "Flat for rent near the station, Rs 12000 a month. ${phoneSender(n = 549)}",
                "oth-17" to
                    "Plot measurement is done, booking open for the surveyor's next slot is Rs 500. " +
                    "${phoneSender(n = 550)}",
                "oth-18" to
                    "Flats in the old block get water at 6. Booking open for tankers, Rs 700. " +
                    "${phoneSender(n = 551)}",
                "oth-19" to
                    "The villa hotel has booking open from Rs 3000 a night. ${phoneSender(n = 552)}",
                "oth-20" to
                    "Booking open for the wedding hall next to the plots, Rs 25000 a day. " +
                    "${phoneSender(n = 553)}",
            )
    }
}
