// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a fill puts into the store: the made-up messages of the practice set, with other numbers and dates.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlin.random.Random

/** The size of the one large chat, and its sender's number. */
internal const val BIG_CHAT = 1_200
internal const val BIG_CHAT_NUMBER = 90_001

private const val NUMBERS = 300
private const val SPAN_MS = 2 * 365 * 24 * 3_600_000L
private const val SENT_EVERY = 20
private const val WORD_EVERY = 25
private const val GROUP_EVERY = 5
private val PHONE_SHAPE = Regex("\\+?[0-9 ]{7,}")

/** A message to put in. Not a data class: its text stays out of any printout. */
internal class Filled(
    val address: String,
    val body: String,
    val dateMs: Long,
    val incoming: Boolean,
    val isPicture: Boolean,
    /** A second recipient, which makes a received picture message a group one. */
    val alsoTo: String? = null,
)

/** [count] messages; every [mmsEvery]th is a picture message, none for 0. */
internal fun fillPlan(
    count: Int,
    mmsEvery: Int,
    big: Boolean,
    seed: Long,
    nowMs: Long,
): Sequence<Filled> {
    val random = Random(seed)
    val step = SPAN_MS / maxOf(count, 1)
    val bigEvery = if (big) maxOf(count / BIG_CHAT, 1) else 0
    var bigLeft = if (big) minOf(BIG_CHAT, count) else 0
    var pictures = 0
    return (0 until count).asSequence().map { index ->
        val source = PracticeSet.all[random.nextInt(PracticeSet.all.size)].sms
        val inBig = bigLeft > 0 && index % bigEvery == 0
        if (inBig) bigLeft--
        val isPicture = !inBig && mmsEvery > 0 && index % mmsEvery == mmsEvery - 1
        if (isPicture) pictures++
        Filled(
            address = if (inBig) phoneSender(BIG_CHAT_NUMBER) else addressFor(source.sender, random),
            body = if (index % WORD_EVERY == 0) source.body + " " + RULE_WORD else source.body,
            // Apart from each other, so that no two are equal, newest first.
            dateMs = nowMs - index * step - random.nextLong(step / 2 + 1),
            incoming = inBig || index % SENT_EVERY != SENT_EVERY - 1,
            isPicture = isPicture,
            alsoTo = if (isPicture && pictures % GROUP_EVERY == 0) phoneSender(NUMBERS + pictures % NUMBERS) else null,
        )
    }
}

// A header stays as it is; a number is one of many, so that the chats are many.
private fun addressFor(
    sender: String,
    random: Random,
) = if (PHONE_SHAPE.matches(sender)) phoneSender(random.nextInt(NUMBERS)) else sender
