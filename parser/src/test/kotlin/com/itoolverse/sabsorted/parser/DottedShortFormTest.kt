// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.sorting.ARRIVAL
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorted
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `O.T.P.` is the word `otp`, and its points end nothing (RULE-6, RULE-59). */
class DottedShortFormTest {
    private val rule = PersonDecisions(spamRules = listOf(SenderSpamRule(SERVICE, ARRIVAL.minusSeconds(60))))

    // Channel, placement, protection and codes, as the quick check and full sorting give them.
    private fun seen(body: String): String {
        val quick = sorter.quickCheck(SERVICE, body, ARRIVAL, ZONE, coveredBySenderRule = true)
        val full = sorted(SERVICE, body, decisions = rule)
        val codes = full.codes.codes.map { it.value }
        check(codes == quick.codes.codes.map { it.value })
        return "${quick.channel} ${full.placement} ${full.codes.isProtected} ${codes.joinToString()}"
    }

    private fun assertSeen(
        expected: String,
        vararg bodies: String,
    ) {
        val wrong = bodies.indices.filter { seen(bodies[it]) != expected }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a sender rule never silences a code named with points`() =
        assertSeen(
            "CODES INBOX true 452981",
            "Your O.T.P. is 452981. Valid for 5 minutes.",
            "Your O.T.P is 452981.",
            "Your O. T. P. is 452981.",
            "YOUR O.T.P. IS 452981",
            "452981 is your O.T.P. Do not share it.",
            "आपका ओ.टी.पी. ४५२९८१ है।",
            "आपका ओ. टी. पी. 452981 है।",
            "आपका ओ.टी.पी 452981 है।",
            "Aapka O.T.P. 452981 hai.",
            "आपका ओ॰टी॰पी॰ ४५२९८१ है।",
            "आपका ओ॰ टी॰ पी॰ 452981 है।",
            "आपका ओ॰टी॰पी 452981 है।",
            "Your D.A.C. is 452981.",
            "Your one time P.I.N. is 452981.",
        )

    @Test
    fun `a warning about a dotted code word protects nothing`() =
        assertSeen(
            "SPAM SPAM false ",
            "Never share your O.T.P.",
            "Never share your O.T.P. with anyone.",
            "Do not share your O. T. P with anyone",
            "अपना ओ.टी.पी. किसी को न बताएं।",
            "Kisi ko O.T.P. na batayein.",
            "अपना ओ॰टी॰पी॰ किसी को न बताएं।",
        )

    @Test
    fun `a new sentence after a dotted word still starts one`() {
        // The warning belongs to the second sentence, so it reaches back to no code word.
        assertSeen("CODES INBOX true ", "Keep your O.T.P. Never call 1800 000 0000.")
    }

    @Test
    fun `other points and letters are left as they were`() =
        assertSeen(
            "SPAM SPAM false ",
            "Meet me at P.M. office tomorrow.",
            "The U.P.I. id is shared with 452981 others.",
            "O K. T is for tea. P is for 452981.",
            "Send it to O.\nT.\nP. 452981",
            "A.B.C.D. 452981 is the flat number.",
            "Grade O.T. 452981 files",
        )
}
