// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.Prints
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.CountryOfSim
import com.itoolverse.sabsorted.data.sync.RowSource
import com.itoolverse.sabsorted.data.sync.SortedFacts
import com.itoolverse.sabsorted.data.sync.quickCheckFindsCode
import com.itoolverse.sabsorted.data.sync.rowFor
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category
import java.time.ZoneOffset

// The row the writer would make for a message that sorting has not read, placed by the same function. A
// rule never moves one to Spam, as it may hold a code; only the person's own mark on it does, and never one
// with a code, which a mark made earlier or elsewhere can be on. That is said to the placing function as
// "protected as a code". A message read without its text is placed by the mark, and read whole before a list
// shows it.
@Suppress("LongParameterList") // What the writer's function for a row takes.
internal suspend fun standIn(
    message: StoredMessage,
    prints: Prints,
    note: MessageDecisionRow?,
    decisions: DecisionSnapshot?,
    keys: KeyMaker,
    countries: CountryOfSim,
): MessageRow {
    val markedAt = note?.markedSpamAt
    val notSpamAt = note?.notSpamAt
    val marked = markedAt != null && (notSpamAt == null || markedAt > notSpamAt)
    val facts =
        SortedFacts(
            prints.fingerprint,
            prints.exact,
            null,
            null,
            null,
            null,
            Category.GENERAL,
            null,
            "",
            null,
            // Whether there is a code does not turn on the time zone.
            !marked || quickCheckFindsCode(message, ZoneOffset.UTC),
            "",
            0,
            0,
            null,
            "",
        )
    val country = note?.country ?: countries.ofSim(message.subId)
    return rowFor(
        message,
        RowSource(facts, old = null, markedStale = false, note = note, country = country),
        keys,
        decisions ?: DecisionSnapshot(0, emptyList(), emptyList(), emptyList(), null, false),
    )
}
