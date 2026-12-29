// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The scam patterns of RULE-40, one function for each row of its table, with the words of that row.

// The words of SCAM-4, the one scam pattern about earning.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// SCAM-4
private val EARN = setOf("earn", "kamao", "kamaye", "kamayein", "kamaiye", "कमाएं", "कमाओ", "कमाइए")
private val SPEAKERS = setOf("i", "we", "he", "she", "they")
private const val EARNING_REACH = 6
private val OFTEN =
    Phrases("daily", "per day", "a day", "रोज़", "roz", "part time", "work from home", "घर बैठे", "ghar baithe")

// Work done from the sofa, which a wage, an allowance and a discount by the day are not.
private val FROM_HOME =
    Phrases("part time", "पार्ट टाइम", "work from home", "वर्क फ्रॉम होम", "घर बैठे", "ghar baithe", "ghar bethe")

// A recruiter is written to; a shift, an allowance or a cover by the day is asked about on the phone.
private val WRITE_TO = Phrases("msg", "message", "whatsapp", "telegram")

// `Get Rs 3000 per day` earns by itself, unlike a wage that somebody `will get`.
private val GET_DAILY = Phrases("get ₹ per day")
private val WAGE_WORDS = setOf("will", "you'll", "shall", "may", "to", "i", "we", "he", "she", "they")
private const val TOO_MUCH_FOR_A_DAY_PAISE = 200_000L

// Money that grows on money put in is a saving scheme's talk, not this pattern.
private val SAVING = Phrases("interest", "deposit", "ब्याज")

internal fun isEasyMoney(input: PatternInput): Boolean =
    input.hasLinkOrNumber &&
        !SAVING.isIn(input.text) &&
        OFTEN.isIn(input.text) &&
        (offersEarnings(input.text) || (isWrittenTo(input) && promisesDaily(input.text)))

private fun isWrittenTo(input: PatternInput): Boolean = input.hasLink || WRITE_TO.isIn(input.text)

private fun promisesDaily(text: MessageText): Boolean =
    FROM_HOME.isIn(text) &&
        GET_DAILY.all(text).any {
            val amount = text.words[it.first + 1].amount
            val before = text.words.getOrNull(it.first - 1)?.text
            before !in WAGE_WORDS && amount != null && amount.paise >= TOO_MUCH_FOR_A_DAY_PAISE
        }

// An earning word with an amount near it, unless it tells what somebody earns: `I earn`, `they now earn`.
private fun offersEarnings(text: MessageText): Boolean {
    var spokenIn = -1
    return text.words.indices.any { at ->
        val word = text.words[at]
        if (word.text.substringBefore('\'') in SPEAKERS) spokenIn = word.sentence
        word.text in EARN &&
            word.sentence != spokenIn &&
            (at - EARNING_REACH - 1..at + EARNING_REACH + 1).any {
                val near = text.words.getOrNull(it)
                near?.amount != null && near.sentence == word.sentence
            }
    }
}
