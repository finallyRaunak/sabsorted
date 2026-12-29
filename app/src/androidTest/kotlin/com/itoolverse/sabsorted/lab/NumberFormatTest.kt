// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.telephony.PhoneNumberUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * London numbers of a range that Ofcom, the British regulator, keeps free for use in drama,
 * 020 7946 0000 to 0999, so none of them is anybody's. Source: Ofcom, "Telephone numbers for use
 * in TV and radio drama programmes",
 * https://www.ofcom.org.uk/phones-and-broadband/phone-numbers/numbers-for-drama
 */
private val FREE_ENDINGS = listOf("000", "123", "999")

/** One of them as written from abroad. */
private fun internationalForms(ending: String) =
    listOf(
        "+442079460$ending",
        "+44 20 7946 0$ending",
        "+44-20-7946-0$ending",
        "+44 (0)20 7946 0$ending",
        "00442079460$ending",
        "0044 20 7946 0$ending",
    )

/** The same number as written in Britain. */
private fun nationalForms(ending: String) =
    listOf(
        "02079460$ending",
        "020 7946 0$ending",
        "020-7946-0$ending",
        "(020) 7946 0$ending",
    )

/** The same kinds of form of a made-up Indian number, which no library takes for a real one. */
private fun madeUpIndianForms(ending: String) =
    listOf(
        "+9155500$ending",
        "+91 55500 $ending",
        "+91-55500-$ending",
        "+91 (555) 00$ending",
        "9155500$ending",
        "0091 55500 $ending",
        "055500 $ending",
        "55500 $ending",
        "55500-$ending",
        "55500$ending",
    )

/**
 * What `formatNumberToE164` makes of written forms of one number. The British numbers show that it
 * joins the written forms of a valid number. They say nothing about Indian forms.
 */
@RunWith(AndroidJUnit4::class)
class NumberFormatTest {
    /** Skipped, not passed, where the library will not take even the full international form. */
    @Test
    fun acceptedFormsOfOneFreeBritishNumberGiveOneResult() {
        FREE_ENDINGS.forEach { ending ->
            val canonical = "+442079460$ending"
            val taken = PhoneNumberUtils.formatNumberToE164(canonical, "GB")
            if (taken == null) note("british_canonical_refused ending=$ending")
            assumeTrue("the library refuses the full form of a number free for drama", taken != null)
            assertEquals("the full form", canonical, taken)

            val forms = internationalForms(ending) + nationalForms(ending)
            val results = forms.map { PhoneNumberUtils.formatNumberToE164(it, "GB") }
            val refused = results.indices.filter { results[it] == null }
            note("british ending=$ending refused_forms=" + refused.joinToString(",").ifEmpty { "none" })

            assertEquals(listOf(canonical), results.filterNotNull().distinct())
            // Without this the full form would only have been compared with itself.
            val national = results.takeLast(nationalForms(ending).size)
            assertTrue("no national form is accepted", canonical in national)
        }
    }

    /** The data model's rule for numbers Android calls not valid: none is given a country form. */
    @Test
    fun numbersThatAreNotValidGiveNull() {
        listOf("00000", "01234", "09999").forEach { ending ->
            val results = madeUpIndianForms(ending).map { PhoneNumberUtils.formatNumberToE164(it, "IN") }

            assertEquals(List<String?>(results.size) { null }, results)
        }
    }
}
