// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Made-up ordinary messages that are close to scam wording. None may match a pattern. */
class LookAlikeMessagesTest {
    @Test
    fun `no message close to scam wording matches a pattern`() {
        val hit = LOOK_ALIKE.filter { (_, body) -> patternOf(body) != null }.map { it.first }
        assertEquals(emptyList<String>(), hit)
    }

    private companion object {
        val LOOK_ALIKE =
            listOf(
                "kyc01" to
                    "Nila Bank: dear customer, your KYC is due for renewal. Visit your home branch with ID " +
                    "proof. Call +91 55500 00011",
                "kyc02" to
                    "Your KYC has been updated. Your account is not blocked. Queries call 1800 555 0000",
                "kyc03" to
                    "Sir your card is ready, please collect from branch. If lost, we blocked the old one. " +
                    "Call +91 55500 00012",
                "kyc04" to
                    "If you lose your card, get it blocked at once. Helpline +91 55500 00013",
                "kyc05" to
                    "Your account was blocked earlier, now it is active again. Call +91 55500 00014 if any " +
                    "issue",
                "kyc06" to
                    "To get your card blocked call +91 55500 00015",
                "kyc07" to
                    "Papa your sim is blocked? call me on this number ${phoneSender(n = 323)}",
                "kyc08" to
                    "Bhai tumhara nahi, aapka card block ho gaya kya? mujhe call karo ${phoneSender(n = 324)}",
                "kyc09" to
                    "आपका खाता चालू है। कोई भी कार्ड ब्लॉक नहीं हुआ। कॉल करें +91 55500 00016",
                "kyc10" to
                    "आपका केवाईसी पूरा हो गया है, अब खाता बंद नहीं होगा। शाखा +91 55500 00017",
                "kyc11" to
                    "Aapka account band nahi hoga, form jama ho gaya hai. Call ${phoneSender(n = 325)}",
                "kyc12" to
                    "Your account statement is attached. We have suspended the SMS charges. " +
                    "http://nila.example/s",
                "kyc13" to
                    "Your gym card expired last week, renew at the desk. Call +91 55500 00018",
                "kyc14" to
                    "Your library card will be deactivated if books are not returned by Friday. Call +91 " +
                    "55500 00019",
                "kyc15" to
                    "Your parking card has been deactivated as you asked. Society office " +
                    "${phoneSender(n = 326)}",
                "ele01" to
                    "Power will be cut Sunday 10 to 2 for line maintenance. Queries 1912 or call +91 55500 " +
                    "00020",
                "ele02" to
                    "Electricity disconnected in our lane since morning, did you pay the pending bill? call " +
                    "me ${phoneSender(n = 327)}",
                "ele03" to
                    "Gas and electricity bill is unpaid for the flat, landlord said it may be disconnected. " +
                    "Can you pay today? ${phoneSender(n = 328)}",
                "ele04" to
                    "बिजली कल कटेगी, मरम्मत के काम के लिए। बकाया बिल वाले भी ध्यान दें। " +
                    "${phoneSender(n = 329)}",
                "ele05" to
                    "Your gas connection KYC is pending. Visit agency with book. Call +91 55500 00021",
                "ele06" to
                    "Power backup charge is unpaid by two flats. No disconnection planned, please pay at " +
                    "society office ${phoneSender(n = 330)}",
                "ele07" to
                    "Bijli ka bill jama nahi hua to line kat jayegi, papa ko bol dena. Call " +
                    "${phoneSender(n = 331)}",
                "job01" to
                    "Interview is confirmed for Monday 11 am at our office. Bring resume. Call +91 55500 " +
                    "00022",
                "job02" to
                    "Part time tutor needed, 2 hours daily, Rs 6000 per month. Call ${phoneSender(n = 332)} " +
                    "if interested",
                "job03" to
                    "We are hiring delivery staff. Salary Rs 18,000. Interview daily 10-4. Call +91 55500 " +
                    "00023",
                "job04" to
                    "Work from home allowed tomorrow. You earn leave of 1 day for Sunday duty. Call " +
                    "${phoneSender(n = 333)}",
                "job05" to
                    "You can earn Rs 500 extra if you work overtime today. Call supervisor " +
                    "${phoneSender(n = 334)}",
                "job06" to
                    "Maid available for daily cleaning, she will earn Rs 3000 monthly. Call " +
                    "${phoneSender(n = 335)}",
                "job07" to
                    "घर बैठे पढ़ाई करें, ट्यूशन फ़ीस Rs 500 महीना। कॉल ${phoneSender(n = 336)}",
                "job08" to
                    "Kitna kamaye aaj? Rs 800 hua kya daily wala? call ${phoneSender(n = 337)}",
                "job09" to
                    "Beta mehnat se padho, khoob kamao. Rs 2000 bheje hain, roz phone karna " +
                    "${phoneSender(n = 338)}",
                "par01" to
                    "Your parcel is at the gate. Call +91 55500 00024. Pay Rs 250 cash.",
                "par02" to
                    "Courier: your package could not be delivered, address incomplete. Update at " +
                    "https://dakiya.example/u",
                "par03" to
                    "Your parcel is blocked at the hub due to unpaid charges of Rs 40. Call +91 55500 00025",
                "par04" to
                    "Your shipment card is on hold, call courier ${phoneSender(n = 339)}",
                "loan01" to
                    "Your loan EMI of Rs 4,500 is due on 5 Jan. Pay at https://nila.example/pay",
                "loan02" to
                    "Hi, your loan papers are ready for signature. Branch ${phoneSender(n = 340)}",
                "loan03" to
                    "Did you get the pre-approved loan message too? I did not apply. See " +
                    "https://news.example/x",
                "loan04" to
                    "Maine instant loan app delete kar diya, tum bhi apply karein mat. Details " +
                    "https://police.example/warn",
                "loan05" to
                    "Loan closure certificate ready. Your account is closed, not blocked. Call +91 55500 " +
                    "00026",
                "loan06" to
                    "Friend: beware of instant loan apps, never apply now on any link. Call 1930",
                "prop01" to
                    "The plot papers are with me, registry fee Rs 5000. Call ${phoneSender(n = 341)}",
                "prop02" to
                    "Flat 302 maintenance Rs 2500 pending. Call secretary ${phoneSender(n = 342)}",
                "prop03" to
                    "Flats for sale in our society? Uncle is asking, budget 40 lakh. Call me " +
                    "${phoneSender(n = 343)}",
                "prop04" to
                    "Is the booking open for the villa at the resort? We paid Rs 2000 last time. " +
                    "${phoneSender(n = 344)}",
                "prop05" to
                    "Tempo booking open for shifting your flat, Rs 1500 per trip. Call " +
                    "${phoneSender(n = 345)}",
                "prop06" to
                    "Cylinder booking open now. Flat rate Rs 900. Call +91 55500 00027",
                "prop07" to
                    "Movie booking open, flat Rs 100 off on tickets. https://cinema.example/b",
                "sch01" to
                    "Green Hill School: your ward's admission is confirmed. Fee Rs 12,000 due. Call +91 " +
                    "55500 00028",
                "sch02" to
                    "Exam result: your son has won the quiz. Claim the certificate from office. " +
                    "https://school.example/r",
                "sch03" to
                    "School: ID card lost? Your child's card will be deactivated; call office +91 55500 00029",
                "sch04" to
                    "Annual day lucky draw tickets Rs 50 each, claim prizes at the desk. Call " +
                    "${phoneSender(n = 346)}",
                "sch05" to
                    "Lottery system for nursery admission on Monday, fee Rs 100. List " +
                    "https://school.example/l",
                "sch06" to
                    "Your attendance card is blocked due to fee dues. Contact accounts " +
                    "${phoneSender(n = 347)}",
                "cli01" to
                    "Dr Sen's clinic: your report is ready. Download https://clinic.example/r",
                "cli02" to
                    "Your health card will expire next month, renew free at camp. Call +91 55500 00030",
                "cli03" to
                    "Your blood test is Rs 600, daily 7-10 am. Call ${phoneSender(n = 348)}",
                "coa01" to
                    "Coaching: admissions open. Earn a scholarship up to Rs 10,000. Classes daily. Call " +
                    "${phoneSender(n = 349)}",
                "coa02" to
                    "Your class for tomorrow is suspended, account of rain. https://coach.example/n",
                "coa03" to
                    "Learn spoken English ghar baithe, fees Rs 999, kamayein better salary. Call " +
                    "${phoneSender(n = 350)}",
                "shop01" to
                    "Sharma Store: your wallet is here, you left it at counter. Call ${phoneSender(n = 351)}",
                "shop02" to
                    "Your card payment machine is blocked, we accept cash or UPI today. " +
                    "${phoneSender(n = 352)}",
                "shop03" to
                    "New stock! Flat 20% off on suits. Visit today. Call ${phoneSender(n = 353)}",
                "shop04" to
                    "Lucky draw this Diwali at Sharma Store, buy above Rs 500. Visit or call " +
                    "${phoneSender(n = 354)}",
                "shop05" to
                    "Our shop win-back offer: rummy and carrom boards at Rs 300, bonus dice free. Call " +
                    "${phoneSender(n = 355)}",
                "shop06" to
                    "Recharge shop: your SIM will be deactivated if KYC not done, TRAI rule. Come with " +
                    "Aadhaar to shop, ${phoneSender(n = 356)}",
                "fam01" to
                    "Mummy, send Rs 2000, my card is blocked. Call on this number ${phoneSender(n = 357)}",
                "fam02" to
                    "Dad I lost my phone, your account se Rs 500 bhej do is number pe ${phoneSender(n = 358)}",
                "fam03" to
                    "Dekho ye link https://news.example/lottery kisi ne Rs 1 crore ki lottery jeeti",
                "fam04" to
                    "I won the lottery ticket from the fair! Rs 100 only haha, see photo " +
                    "https://photo.example/1",
                "fam05" to
                    "You won the game yesterday, claim your Rs 50 from me https://photo.example/2",
                "fam06" to
                    "Rummy night at my place Saturday, bring Rs 100, winner gets bonus laddoo. Call " +
                    "${phoneSender(n = 359)}",
                "fam07" to
                    "Satta mat lagana beta, Rs 500 bhi nahi. Ye news padho https://news.example/satta",
                "fam08" to
                    "Casino wala scene in that film, what a win. Rs 200 ticket https://cinema.example/c",
                "fam09" to
                    "Share this app with family https://apps.example/family.apk it is our school bus tracker",
                "lost01" to
                    "I lost your card sorry, please get it blocked. Call me ${phoneSender(n = 360)}",
                "lost02" to
                    "Your ATM card was found near the temple. Get it from me, call ${phoneSender(n = 361)}",
                "lost03" to
                    "आपका कार्ड मेरे पास है, ब्लॉक मत कराना। कॉल करें ${phoneSender(n = 362)}",
                "lost04" to
                    "Aapka wallet mila hai, card block mat karwana, call ${phoneSender(n = 363)}",
                "tax01" to
                    "Your income tax refund of Rs 4,200 is being processed. Check status on the official " +
                    "portal. Call your CA ${phoneSender(n = 364)}",
                "tax02" to
                    "CA office: claim your tax refund, send Form 16 today. Call ${phoneSender(n = 365)}",
                "tax03" to
                    "Property tax unpaid for previous month bill, electricity office and ward office closed " +
                    "Sunday. Call ${phoneSender(n = 366)}",
                "mis01" to
                    "Your account is safe, do not worry if someone says it is blocked. Call 1930",
                "mis02" to
                    "Bank said your account will not be blocked. Relax. ${phoneSender(n = 367)}",
                "mis03" to
                    "Your account is never suspended for this. Ignore such calls, see " +
                    "https://rbi.example/aware",
                "mis04" to
                    "Is your account blocked? Mine is. Call me ${phoneSender(n = 368)}",
                "mis05" to
                    "Why is your whatsapp account banned and sim blocked? call ${phoneSender(n = 369)}",
                "mis06" to
                    "Your card got declined and blocked at the shop, right? Call me ${phoneSender(n = 370)}",
                "mis07" to
                    "Aapki sim band ho gayi kya? call nahi lag raha, is number pe call karo " +
                    "${phoneSender(n = 371)}",
                "mis08" to
                    "आपका खाता देखा, बैंक आज बंद हो गया था। कल चलें? ${phoneSender(n = 372)}",
            )
    }
}
