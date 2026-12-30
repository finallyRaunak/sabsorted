// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What can happen to the phone, the person and the app, drawn at random from a seed.

package com.itoolverse.sabsorted.data.sequence

import kotlinx.coroutines.flow.first
import kotlin.random.Random

internal const val SECOND = 1_000L
internal const val MINUTE_MS = 60_000L
internal const val DAY_MS = 86_400_000L
internal const val OWN_NUMBER = 99
internal const val LIMIT_MS = 60_000L

internal enum class OpKind(
    val weight: Int,
) {
    // The outside world.
    SMS(14),
    MMS(14),
    REMOVE(8),
    COME_BACK(8),
    COPY(6),
    NEAR_COPY(4),
    NEW_ID(7),
    CONTENT(8),
    PARTIES(7),
    BOX(3),
    READ(4),
    THREAD(3),
    SENT_AT(2),
    UNREAD_PART(9),
    PART_BACK(9),
    CLOCK(4),

    // The person.
    STAR(8),
    CATEGORY(4),
    BIN(12),
    OUT_OF_BIN(5),
    ARCHIVE(8),
    UNARCHIVE(2),
    MARK_SPAM(6),
    NOT_SPAM(5),
    BLOCK(4),
    TRUST(3),
    WORD_RULE(1),
    UNDO(12),
    OLD_HANDLE(3),

    // The phone.
    RENAME(3),
    CONTACTS_AWAY(2),
    CONTACTS_BACK(3),
    CONTACTS_FAIL(1),
    OWN_NUMBER_KNOWN(2),
    ALERTED(4),

    // The app.
    PASS(22),
    OPENED(8),
    STORED(8),
    START(10),
    DEATH(7),
    DERIVED_LOST(4),
    USER_AWAY(3),
    USER_BACK(6),
    STORE_FAILS(3),
}

internal class Op(
    val kind: OpKind,
    val a: Int,
    val b: Int,
    val c: Int,
) {
    override fun toString() = "$kind($a,$b,$c)"
}

internal class Wrong(
    val rule: String,
    detail: String,
) : Exception("$rule: $detail")

internal fun sequenceOf(seed: Int): List<Op> {
    val random = Random(seed)
    val total = OpKind.entries.sumOf { it.weight }
    val count = random.nextInt(8, 45)
    return List(count) {
        var at = random.nextInt(total)
        val kind = OpKind.entries.first { one -> (at < one.weight).also { at -= one.weight } }
        Op(kind, random.nextInt(100_000), random.nextInt(100_000), random.nextInt(100_000))
    }
}
