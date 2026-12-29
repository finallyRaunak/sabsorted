// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename") // Named for the finding, not its result.

// The word lists of RULE-31.

package com.itoolverse.sabsorted.parser.category

import com.itoolverse.sabsorted.parser.text.Phrases

// RULE-31.
internal val OUT_FOR_DELIVERY = Phrases("out for delivery")

// A person may deliver a speech or a baby: in their message these need a parcel beside them.
internal val PARCEL_WORDS =
    Phrases("parcel", "package", "shipment", "courier", "order", "पार्सल", "ऑर्डर")
internal val SENT_OR_DELIVERED =
    Phrases(
        "out for delivery",
        "delivered",
        "shipped",
        "dispatched",
        "handed to",
        "डिलीवरी के लिए",
        "डिलीवर",
        "delivery ke liye",
        "deliver ho",
        "deliver {hua}",
        "deliver {hoga}",
        "deliver kar diya",
        "deliver kar di",
        "deliver kar diye",
        "delivery kar diya",
        "delivery kar di",
        "delivery kar diye",
    )

// The wordings from here to the next comment are a seller's: from a phone number they need a sign of one,
// as friends say them of their own parcels, gas and errands.
internal val DISPATCHED =
    Phrases(
        "dispatch ho {gaya}",
        "dispatch kar diya",
        "dispatch {hua}",
        "डिस्पैच हो {gaya}",
        "डिस्पैच कर दिया",
        "डिस्पैच {hua}",
    )
internal val GAS = Phrases("cylinder", "सिलेंडर")
internal val AGENT =
    Moving(
        Phrases("parcel", "package", "shipment", "courier", "order", "पार्सल", "ऑर्डर"),
        Phrases("delivery agent", "delivery executive", "delivery boy", "डिलीवरी एजेंट", "डिलीवरी बॉय"),
    )

// News that a parcel has come to the door.
internal val AT_THE_DOOR =
    Phrases(
        "parcel aaya hai",
        "parcel aa {gaya}",
        "courier aaya hai",
        "courier aa {gaya}",
        "order aa {gaya}",
        "पार्सल आया है",
        "पार्सल आ {gaya}",
        "कूरियर आया है",
        "कूरियर आ {gaya}",
        "ऑर्डर आ {gaya}",
    )

// Tried and not done: news of a parcel all the same, unless it is something sent to a phone or inbox.
internal val ATTEMPTS =
    Phrases(
        "tried to deliver",
        "attempted to deliver",
        "delivery attempt",
        "unable to deliver",
        "could not deliver",
        "could not be delivered",
        "undelivered",
    )
internal val NOT_PARCELS = Phrases("email", "e-mail", "sms", "message", "statement", "e-statement", "mail", "alert")

// Beside one of these, the sentence that also names an e-mail or SMS still speaks of a parcel.
internal val SOLID_PARCELS = Phrases("parcel", "package", "shipment", "courier", "पार्सल")

/** Words that make a delivery only when said of one of [things]. */
internal class Moving(
    val things: Phrases,
    val states: Phrases,
)

internal val MOVING =
    listOf(
        Moving(
            Phrases("parcel", "package", "shipment", "courier", "order"),
            Phrases("arriving", "arrive", "on the way", "at your door", "at your gate", "reached"),
        ),
        Moving(
            Phrases("पार्सल", "ऑर्डर"),
            Phrases(
                "भेज दिया",
                "भेज दी",
                "भेज दिए",
                "भेज{past} {gaya}",
                "पहुंच~",
                "रास्ते में",
                "आएगा",
                "आएगी",
                "आएंगे",
                "आ रहा",
                "आ रही",
                "आ रहे",
            ),
        ),
        Moving(
            Phrases("parcel", "order"),
            Phrases(
                "bhej diya",
                "bhej di",
                "bhej{past} {gaya}",
                "pahunch~",
                "raaste me",
                "raaste mein",
                "raste me",
                "raste mein",
                "aa raha",
                "aa rahi",
                "aa rahe",
                "aayega",
                "aayegi",
                "aayenge",
            ),
        ),
    )

internal val HAS_ARRIVED =
    Phrases(
        "delivered",
        "डिलीवर कर दिया",
        "डिलीवर कर दी",
        "डिलीवर कर दिए",
        "डिलीवर हो {gaya}",
        "डिलीवर किया {gaya}",
        "डिलीवर {hua}",
        "deliver ho {gaya}",
        "deliver {hua}",
        "deliver kar diya",
        "deliver kar di",
        "deliver kar diye",
        "delivery kar diya",
        "delivery kar di",
        "delivery kar diye",
    )
internal val NOT_HAPPENED =
    Phrases(
        "will",
        "to be",
        "would be",
        "shall be",
        "not",
        "wasn't",
        "isn't",
        "hasn't",
        "couldn't",
        "undelivered",
        "नहीं",
        "nahi",
        "nahin",
        "being",
        "can be",
        "may be",
        "never",
        "once",
        "when",
        "until",
        "till",
        "after",
        "get",
        "to have been",
    )

// Said just after: still to come or denied.
internal val TAKEN_BACK = Phrases("{jayega}", "नहीं", "nahi", "nahin")

// These deny or ask only where they end the sentence: `delivered to no. 12` denies nothing.
internal val ENDING_WORDS = Phrases("no", "kya", "क्या")
internal val DELIVERY_CONDITIONS = Phrases("if", "अगर", "यदि", "agar")
