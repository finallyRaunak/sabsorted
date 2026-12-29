// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.text

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PhrasesTest {
    private fun has(
        entry: String,
        body: String,
    ) = Phrases(entry).isIn(MessageText.of(body))

    private fun all(
        entry: String,
        vararg bodies: String,
    ) {
        for (body in bodies) assertTrue(has(entry, body), "$entry: $body")
    }

    private fun none(
        entry: String,
        vararg bodies: String,
    ) {
        for (body in bodies) assertFalse(has(entry, body), "$entry: $body")
    }

    @Test
    fun `entries match whole words only`() {
        all("due", "amount due today", "DUE.")
        none("due", "overdue", "dues")
    }

    @Test
    fun `entries are folded like the text`() {
        all("कमाएँ", "कमाएं")
        all("फ़्लाइट", "फ्लाइट")
        all("OTP", "otp")
    }

    @Test
    fun `hyphenated entries split like the text`() {
        all("one-time password", "one time password", "One-Time Password")
    }

    @Test
    fun `a stem with a tilde takes any ending or none`() {
        all("डाल~", "डाल", "डालें", "डालिए", "डालेंगे")
        all("daal~", "daal", "daalein", "daaliye", "daalna")
        all("पहुंच~", "पहुँचा", "पहुंचेगी")
        none("daal~", "daalu", "daaliyega")
    }

    @Test
    fun `a past stem takes three endings only`() {
        all("कट{past}", "कटा", "कटी", "कटे")
        all("nikal{past}", "nikala", "nikali", "nikale")
        none("कट{past}", "कट", "कटेगा")
        none("nikal{past}", "nikal", "nikalo")
    }

    @Test
    fun `braced forms stand for their words`() {
        all("भुगतान {hua}", "भुगतान हुआ", "भुगतान हुए", "भुगतान hui")
        all("कट {gaya}", "कट गया", "कट गई", "कट gaye", "कट गये")
        all("debit {hoga}", "debit hoga", "debit होंगे")
        all("kat {jayega}", "kat jayega", "kat जाएंगी")
        all("{wala} x", "होने वाली x", "hone wale x")
        all("भर {dein}", "भर दें", "भर दीजिये", "भर do")
        all("अर्ज {karein}", "अर्ज करें", "अर्ज kijiye")
        none("कट {gaya}", "कट", "कट गयीं")
    }

    @Test
    fun `an unknown braced name or a braced name in the wrong place is refused`() {
        for (entry in listOf("{nope}", "x {gya}", "x{hua}", "{past}", "~", "")) {
            assertThrows(IllegalArgumentException::class.java, { Phrases(entry) }, entry)
        }
    }

    @Test
    fun `a percent sign stands for any percentage and a rupee sign for any amount`() {
        all("% off", "50% off", "Flat 7.5% OFF")
        none("% off", "50 off")
        all("flat ₹ off", "flat Rs 200 off", "flat 200/- off")
        none("flat ₹ off", "flat 200 off")
    }

    @Test
    fun `a phrase never crosses a sentence end`() {
        none("do not share", "do not. share", "do not\nshare")
    }

    @Test
    fun `the longest entry that starts at a word wins`() {
        val phrases = Phrases("one", "one time password", "one time", "password")
        val text = MessageText.of("one time password x")
        val match = phrases.at(text, 0)
        assertEquals(0 to 2, match?.first to match?.last)
        assertNull(phrases.at(text, 1))
        assertEquals(listOf(0 to 2, 2 to 2), phrases.all(text).map { it.first to it.last })
        assertEquals(0, phrases.first(text)?.first)
        assertNull(phrases.first(MessageText.of("")))
    }

    @Test
    fun `a literal part that is not one word is refused`() {
        for (entry in listOf("rs.", "a.b", "x!", "500/-", "a/b", "(x)")) {
            assertThrows(IllegalArgumentException::class.java, { Phrases(entry) }, entry)
        }
        Phrases("a/c", "ward's", "50%", "कमाएँ", "% off", "flat ₹ off")
    }

    @Test
    fun `a stem with a tilde takes the vowel sign form written with ya`() {
        all("डाल~", "डालिये")
    }
}
