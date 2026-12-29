// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorted
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Duration
import com.itoolverse.sabsorted.parser.sorting.ARRIVAL as SORTED_AT

/** Each code of a message has its own lifetime (RULE-21). */
class CodeOwnValidityTest {
    // Code and stated minutes, `-` where nothing is stated, as full sorting and the quick check give them.
    private fun lifetimes(body: String): String {
        val full = sorted(SERVICE, body).codes.codes
        val quick = sorter.quickCheck(SERVICE, body, SORTED_AT, ZONE).codes.codes
        check(full.map { it.expiresAt } == quick.map { it.expiresAt })
        return full.joinToString(" ") {
            val minutes = Duration.between(SORTED_AT, it.expiresAt).toMinutes()
            "${it.value}:${if (it.expiryStated) minutes.toString() else "-"}"
        }
    }

    private fun assertLifetimes(vararg cases: Pair<String, String>) {
        val wrong = cases.indices.filter { lifetimes(cases[it].first) != cases[it].second }
        assertEquals(emptyList<Int>(), wrong.map { it + 1 }, "wrong cases")
    }

    @Test
    fun `a length in a code's own sentence is its own`() =
        assertLifetimes(
            "Login OTP 352781 valid for 30 minutes. Payment OTP 486239 valid for 5 minutes." to "352781:30 486239:5",
            "लॉगिन ओटीपी 352781 30 मिनट के लिए मान्य। भुगतान ओटीपी 486239 5 मिनट के लिए मान्य।" to
                "352781:30 486239:5",
            "Login OTP 352781 30 minute tak valid. Payment OTP 486239 5 minute tak valid." to "352781:30 486239:5",
            "Login OTP 352781 valid for 30 minutes, payment OTP 486239 valid for 5 minutes." to "352781:30 486239:5",
            "Login OTP 352781 valid for 30 minutes. Payment OTP 486239." to "352781:30 486239:-",
            "Login OTP: 352781\nValid for 30 minutes\nPayment OTP: 486239\nValid for 5 minutes" to
                "352781:30 486239:5",
        )

    @Test
    fun `a length in a sentence without a code holds for those that have none`() =
        assertLifetimes(
            "Login OTP 352781. Payment OTP 486239. Both valid for 10 minutes." to "352781:10 486239:10",
            "Login OTP 352781 valid for 30 minutes. Payment OTP 486239. Codes are valid for 10 minutes." to
                "352781:30 486239:10",
            "Your OTP codes are 352781 and 486239, valid for 10 minutes." to "352781:10 486239:10",
            "Valid for 10 minutes: OTP 352781 or 486239" to "352781:10 486239:10",
            "Your OTP is 352781. Valid for 10 minutes." to "352781:10",
            "OTP 352781 valid for 10 minutes. Offer valid for 30 minutes." to "352781:10",
            "Your OTP is 352781. It is valid for 2 hours 30 minutes." to "352781:150",
            "352781 is your OTP. Do not share it." to "352781:-",
            "Valid for 10 minutes. Your OTP is 352781." to "352781:10",
            "आपका ओटीपी 352781 है। 10 मिनट के लिए मान्य।" to "352781:10",
        )
}
