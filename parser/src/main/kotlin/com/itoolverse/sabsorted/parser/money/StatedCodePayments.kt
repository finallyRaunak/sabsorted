// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.text.MessageText

// `445566 is your OTP. Purchase of Rs 500 at KARTLY.`: the code is stated, the payment is only named, and
// the message says nothing else (RULE-27). Any other word, in any sentence, leaves the payment as made.

private const val OTP = "(?:otp|one time password|verification code|ओटीपी)"

// Said beside a code, and about nothing but the code.
private const val ABOUT_THE_CODE =
    "(?:(?:do not|don't|never) share (?:it|this|this otp|your otp|otp)(?: with anyone)?" +
        "|valid for [0-9]+ (?:minutes|mins)|किसी को न बताएं|kisi ko na batayein)"

private val STATED =
    shape(
        "(?:n is your $OTP|(?:your |the )?$OTP (?:is(?: :)?|:) n" +
            "|n (?:आपका $OTP है|aapka $OTP hai)|(?:आपका $OTP n है|aapka $OTP n hai))(?: , $ABOUT_THE_CODE)?",
    )
private val FILLER = shape(ABOUT_THE_CODE)

private const val NOUN = "(?:purchase|txn|transaction|trxn|withdrawal|wdl|transfer|payment)"
private const val MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)"

// Where, with what and on which day; nothing that tells how it ended.
private const val DETAIL =
    "(?: (?:at|to) \\p{L}+| (?:on|from|with|using) (?:your )?(?:(?:debit|credit) )?(?:card|a/c) (?:ending )?(?:acc|n)" +
        "| on [0-9]{1,2} $MONTH(?: n)?){0,6}"
private val NAMED_PAYMENT = shape("(?:a )?$NOUN of ₹$DETAIL")

/** The sentences with a payment that a stated code leaves open. */
internal fun statedCodePayments(text: MessageText): Set<Int> {
    val shapes = text.shapes()
    val payments = shapes.filterValues(NAMED_PAYMENT::matches).keys
    val codes = shapes.filterValues(STATED::matches).keys
    val others = shapes.filterKeys { it !in payments && it !in codes }.values
    val bare = codes.isNotEmpty() && others.all(FILLER::matches)
    return if (bare) payments else emptySet()
}
