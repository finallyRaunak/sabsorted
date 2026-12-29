// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Placement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** One public notice in five languages: language and script never raise a signal. */
class NoticeLanguagesTest {
    private val notices =
        listOf(
            "Ward notice: electricity will be off on Sunday from 10 to 2 for line work. Details nila.example/ward",
            "वार्ड सूचना: लाइन के काम के लिए रविवार को 10 से 2 बजे तक बिजली बंद रहेगी। विवरण nila.example/ward",
            "Ward soochna: line ke kaam ke liye Sunday ko 10 se 2 baje tak bijli band rahegi. nila.example/ward",
            "ওয়ার্ড বিজ্ঞপ্তি: লাইনের কাজের জন্য রবিবার ১০টা থেকে ২টা পর্যন্ত বিদ্যুৎ বন্ধ থাকবে। nila.example/wardএ দেখুন",
            "வார்டு அறிவிப்பு: பாதை பணிக்காக ஞாயிறு 10 முதல் 2 வரை மின்சாரம் இருக்காது. nila.example/wardல் பார்க்கவும்",
        )

    @Test
    fun `the notice is never spam and never warned of`() {
        listOf(GOVERNMENT, PHONE).forEach { sender ->
            notices.forEachIndexed { case, body ->
                val result = sorted(sender, body)
                assertEquals(Placement.INBOX, result.placement, "case $case")
                assertEquals(0, result.warnings.size, "case $case")
            }
        }
    }
}
