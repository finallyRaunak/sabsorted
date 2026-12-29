// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.jupiter.api.Test

/** A prize with no link and no number to ring leads nowhere, so it is left in the inbox. */
class PrizeNeedsAWayTest {
    private val won = "Congratulations! You won the first prize of Rs 5,000 in the Demo Nagar rangoli contest."

    @Test
    fun `a prize without a link or a number is left alone`() =
        noMatch(
            "$won Claim it on Sunday, 5 pm at the hall.",
            "$won Claim it from the secretary.",
            "You have won Rs 5,000 in our society lucky draw, claim at the office by 6 pm",
            "आपने जीते ₹5,000, रविवार को हॉल में क्लेम करें",
        )

    @Test
    fun `a prize with a link or a number still matches`() =
        matches(
            SpamFinding.PRIZE,
            "You won Rs 5,000! Claim at https://prize.example/win",
            "You won Rs 5,000! Claim now, call ${phoneSender(n = 12)}",
            "You have won a lottery of Rs 5,00,000. Claim: call ${phoneSender(n = 13)}",
            "You won Rs 10,000! Claim here https://claim.example/c",
            "You won Rs 25,000! To claim, call ${phoneSender(n = 14)}",
            "Congratulations, you won Rs 5,000. Collect now: https://gift.example/c",
        )
}
