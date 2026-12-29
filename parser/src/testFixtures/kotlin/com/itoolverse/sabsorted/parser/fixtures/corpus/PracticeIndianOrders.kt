// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.fixtures.corpus

import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

private val shop = businessSender("DMZIPB", SenderType.SERVICE)
private val courier = businessSender("DMPIGN", SenderType.SERVICE)
private val rail = businessSender("DMSKYL", SenderType.TRANSACTIONAL)
private val gas = businessSender("DMGASS", SenderType.SERVICE)
private val clinic = businessSender("DMMEDI", SenderType.SERVICE)
private val cloth = businessSender("DMTHRD", SenderType.PROMOTIONAL)
private val office = businessSender("DMSEVA", SenderType.GOVERNMENT)

/** Orders, trips, refunds, offers, scams and everyday talk as Indian senders and people write them. */
val practiceIndianOrders: List<Draft> =
    family("everyday-hi", Language.HINDI, shop) {
        message(1, ExpectedCategory.ORDERS, "आपका पार्सल आज शाम तक पहुँच जाएगा। कृपया घर पर रहें।", from = courier)
        message(
            2,
            ExpectedCategory.ORDERS,
            "आपका ऑर्डर पैक हो गया है और कल रवाना होगा।",
        )
        message(3, ExpectedCategory.ORDERS, "आपका गैस सिलेंडर आज डिलीवर होगा। रसीद तैयार रखें।", from = gas)
        message(
            4,
            ExpectedCategory.ORDERS,
            "डॉ. मेहता के साथ आपका अपॉइंटमेंट 14 नवंबर को सुबह 11 बजे तय हो गया है।",
            from = clinic,
        )
        message(
            5,
            ExpectedCategory.ORDERS,
            "आपके ऑर्डर का ₹450 रिफ़ंड आपके खाते में भेज दिया गया है।",
            Expected(amountPaise = paise("450")),
        )
        message(
            6,
            ExpectedCategory.OFFERS,
            "दीवाली धमाका! सभी साड़ियों पर 40% तक की छूट, सिर्फ़ रविवार तक।",
            from = cloth,
        )
        message(
            7,
            ExpectedCategory.GENERAL,
            "ग्राम पंचायत सूचना: गुरुवार को पानी की आपूर्ति बंद रहेगी। पानी भरकर रखें।",
            from = office,
        )
        message(
            8,
            ExpectedCategory.PEOPLE,
            "बेटा, दूध और सब्ज़ी लेते आना। पापा का पार्सल भी पड़ोस वाली आंटी के यहाँ रखा है।",
            from = phoneSender(n = 30),
        )
        message(
            9,
            ExpectedCategory.PEOPLE,
            "भाभी जी, इस महीने का किराया 8500 रुपये और बिजली का 640 अलग है, जब सुविधा हो दे देना।",
            Expected(amountPaise = paise("8500")),
            from = phoneSender(n = 31),
        )
        message(
            10,
            ExpectedCategory.PEOPLE,
            "बधाई! आपने लॉटरी में ₹25 लाख जीते हैं। राशि पाने के लिए अभी क्लिक करें: lucky-prize.example/win",
            Expected(
                amountPaise = paise("2500000"),
                mayBeSpam = true,
                suspicious = true,
                warnings = setOf(Warning.SUSPICIOUS_LINK),
            ),
            from = phoneSender(n = 32),
        )
    } +
        family("everyday-hl", Language.HINGLISH, shop) {
            message(
                11,
                ExpectedCategory.ORDERS,
                "Aapka parcel aaya hai, gate par delivery boy khada hai.",
                from = courier,
            )
            message(12, ExpectedCategory.ORDERS, "Aapka order pack ho gaya hai, kal dispatch hoga.")
            message(
                13,
                ExpectedCategory.ORDERS,
                "Aapki train 09999 ka PNR DX40817 confirm ho gaya, coach S4 seat 22.",
                from = rail,
            )
            message(
                14,
                ExpectedCategory.ORDERS,
                "Aapka order cancel ho gaya, Rs 320 refund 3 din me wapas aa jayega.",
                Expected(amountPaise = paise("320")),
            )
            message(15, ExpectedCategory.ORDERS, "Order place nahi ho paya. Kripya dobara try karein.")
            message(
                16,
                ExpectedCategory.OFFERS,
                "Weekend sale: har kurti par flat Rs 150 off, jaldi order karo!",
                Expected(amountPaise = paise("150")),
                from = cloth,
            )
            message(
                17,
                ExpectedCategory.PEOPLE,
                "Bhaiya aaj light nahi hai, subah se bijli wale kaam kar rahe hain. Inverter chala lena.",
                from = phoneSender(n = 33),
            )
            message(
                18,
                ExpectedCategory.PEOPLE,
                "Didi aapka blouse ready hai, 250 rupaye silai. Shaam ko le jaana.",
                Expected(amountPaise = paise("250")),
                from = phoneSender(n = 34),
            )
            message(
                19,
                ExpectedCategory.PEOPLE,
                "Aapka bank account aaj band ho jayega, KYC update karein: nila-kyc.example/verify",
                Expected(
                    mayBeSpam = true,
                    suspicious = true,
                    warnings = setOf(Warning.SUSPICIOUS_LINK, Warning.SENDER_MISMATCH),
                ),
                from = phoneSender(n = 35),
            )
            message(
                20,
                ExpectedCategory.PEOPLE,
                "Ghar baithe mobile se kamaye Rs 3000 per day. WhatsApp karein +915550000036",
                Expected(amountPaise = paise("3000"), mayBeSpam = true),
                from = phoneSender(n = 36),
            )
        } +
        family("everyday-mix-hi", Language.HINDI, courier) {
            message(
                21,
                ExpectedCategory.ORDERS,
                "आपका parcel out for delivery है, OTP की ज़रूरत नहीं।",
                Expected(codeProtected = true),
            )
            message(
                22,
                ExpectedCategory.ORDERS,
                "Return pickup scheduled है, कृपया item पैक करके रखें।",
                from = shop,
            )
        } +
        family("everyday-mix-hl", Language.HINGLISH, shop) {
            message(23, ExpectedCategory.ORDERS, "Your laundry order ready hai, please shaam tak collect karein.")
            message(
                24,
                ExpectedCategory.ORDERS,
                "Flight DX-412 aaj delayed hai, new departure 19:40 from gate 7.",
                from = rail,
            )
            message(
                25,
                ExpectedCategory.PEOPLE,
                "Uncle society meeting Sunday 11 baje hai, maintenance Rs 1200 saath le aana please.",
                Expected(amountPaise = paise("1200")),
                from = phoneSender(n = 37),
            )
        } +
        family("everyday-en", Language.ENGLISH, clinic) {
            message(26, ExpectedCategory.ORDERS, "Your lab report is ready. Please collect it from the front desk.")
            message(
                27,
                ExpectedCategory.ORDERS,
                "The flight DX-208 on 18 Nov is rescheduled to 21:15. Check your new boarding time.",
                from = rail,
            )
            message(
                28,
                ExpectedCategory.ORDERS,
                "Your order could not be placed. No money was taken from you.",
                from = shop,
            )
            message(
                29,
                ExpectedCategory.PEOPLE,
                "Hi, your flat's water tank gets cleaned on Saturday. Keep the taps shut till noon.",
                from = phoneSender(n = 38),
            )
            message(
                30,
                ExpectedCategory.PEOPLE,
                "Your net banking will be blocked today. Update PAN now at nila-netbank.example/login",
                Expected(mayBeSpam = true, suspicious = true, warnings = setOf(Warning.SUSPICIOUS_LINK)),
                from = phoneSender(n = 39),
            )
        } +
        family("everyday-more", Language.HINGLISH, phoneSender(n = 40)) {
            message(
                31,
                ExpectedCategory.PEOPLE,
                "Aunty ji, dukaan se aapka saman bhej diya hai, chhotu le ke aa raha hai.",
            )
            message(
                32,
                ExpectedCategory.PEOPLE,
                "Plot ka hisaab: kimat 5 lakh tay hui thi, 2 lakh baaki hai. Kal baith ke baat karte hain.",
                from = phoneSender(n = 41),
            )
            message(
                33,
                ExpectedCategory.ORDERS,
                "Aapki booking confirm hui: cab MH-12 kal subah 6 baje aayegi.",
                from = rail,
            )
        }
