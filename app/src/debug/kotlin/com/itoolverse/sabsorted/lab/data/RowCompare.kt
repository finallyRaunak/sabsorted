// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// One row against its message and against what the decisions of user.db say of it.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.place
import com.itoolverse.sabsorted.data.decisions.warningsText
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList

internal class RowCompare(
    private val decisions: DecisionSnapshot,
    private val ownNumbers: OwnNumbers,
    private val ruleVersion: Int,
    private val numbers: MutableMap<String, Long>,
) {
    private fun count(
        name: String,
        isFault: Boolean,
    ) {
        if (isFault) numbers[name] = (numbers[name] ?: 0) + 1
    }

    /** [message] is null when it could not be read. Returns where the message belongs. */
    fun compare(
        raw: RawMessage,
        message: StoredMessage?,
        row: MessageRow,
        note: MessageDecisionRow?,
    ): MessagePlace {
        count("dateDiffers", row.dateMs != raw.dateMs)
        count("boxDiffers", row.box != raw.box)
        count("readDiffers", row.isRead != raw.isRead)
        count("threadDiffers", row.threadId != raw.threadId)
        if (message != null) {
            val prints = printsOf(message, ownNumbers)
            count("printDiffers", prints.exact != row.exactPrint || prints.fingerprint != row.fingerprint)
        }
        count(
            "oldVersion",
            row.ruleVersion < ruleVersion || row.ruleCategory == null || row.rulesSeq < decisions.wordRulesSeq,
        )
        val expected = place(row, note, decisions)
        count("placeDiffers", expected.placement != row.placement)
        count(
            "shownValuesDiffer",
            expected.category != row.category ||
                expected.reason != row.reason ||
                warningsText(expected.warnings) != row.warnings,
        )
        count("decisionsNotApplied", isNotApplied(row, ownNote(row, note)))
        return expected.placement
    }

    // Said again without the placing code, for the cases that allow one answer only.
    private fun isNotApplied(
        row: MessageRow,
        note: MessageDecisionRow?,
    ): Boolean {
        val wrongCategory = note?.correctedCategory?.let { it != row.category } == true
        return wrongCategory || isInWrongPlace(row, note)
    }

    private fun isInWrongPlace(
        row: MessageRow,
        note: MessageDecisionRow?,
    ): Boolean {
        val trusted = !(row.keyAssumed && decisions.anyAbroad)
        val blocked = row.box.isIncoming && trusted && decisions.isListed(row.senderKey, SenderList.BLOCKED)
        val marked = note?.markedSpamAt
        val notSpam = note?.notSpamAt
        val isMarked =
            marked != null && (notSpam == null || marked > notSpam) && !row.codeProtected && row.ruleCategory != null
        return when {
            note?.binAt != null -> row.placement != MessagePlace.BIN
            blocked -> row.placement != MessagePlace.BLOCKED
            isMarked -> row.placement != MessagePlace.SPAM
            note?.archivedAt != null -> row.placement == MessagePlace.INBOX
            else -> row.placement == MessagePlace.BIN || row.placement == MessagePlace.BLOCKED
        }
    }
}
