// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Which of the messages without a row have to be read whole, told from who they are from or to.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.Prints
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.CountryOfSim
import com.itoolverse.sabsorted.data.user.MessageDecisionRow

private val NO_PRINTS = Prints("", "")

// The order of the lists: of two at one time, the one they meet first is the chat's newest.
private val NEWEST_CANDIDATE =
    compareByDescending<Candidate> { it.listDateMs }
        .thenByDescending { it.ref.id }
        .thenBy { it.ref.kind == MessageKind.MMS }

/** A message that can show its chat, by what its parties say. */
private class Candidate(
    val ref: MessageRef,
    val chatKey: String,
    val listDateMs: Long,
)

/**
 * The older messages of one chat: they are read only when [newest], which is read before them, turns out not to
 * be in the list as of [chatKey].
 */
internal class Behind(
    val newest: MessageRef,
    val chatKey: String,
    val older: List<MessageRef>,
)

/** [first] are to be read whole now. [sides] are entries that only settle where a chat is. */
internal class Triage(
    val first: List<MessageRef>,
    val behind: List<Behind>,
    val sides: List<ListEntry>,
)

/**
 * A message with no row is what the stand-in makes of it, and of that the keys, the place and the list date
 * need no text. It is made with the note at its ref and without, as a light read cannot tell whose note that
 * is, and the message is left out only when neither way belongs to the list.
 *
 * Who a message is from or to is asked of the store each time and never held for a later list: Android writes
 * the addresses of a picture message after its row, and can give an id to another message, without saying when.
 */
internal class Unrowed(
    private val sources: ListSources,
    private val spec: ListSpec,
    private val isSettled: (chatKey: String, listDateMs: Long) -> Boolean,
) {
    suspend fun triage(
        stubs: List<MessageStub>,
        notes: Map<MessageRef, MessageDecisionRow>,
        decisions: DecisionSnapshot?,
    ): Triage {
        val whole = mutableListOf<MessageRef>()
        val sides = mutableListOf<ListEntry>()
        val showing = mutableListOf<Candidate>()
        if (stubs.isNotEmpty()) {
            val headers = headers(stubs)
            val keys = KeyMaker(sources.formatter, sources.ownNumbers())
            val countries = sources.countries.remembering()
            stubs.forEach { stub ->
                val header = headers[stub.ref]
                if (header == null) {
                    whole += stub.ref
                } else {
                    val ways = ways(header, notes[stub.ref], decisions, keys, countries)
                    sort(stub.ref, ways, whole, sides, showing)
                }
            }
        }
        return grouped(whole, sides, showing)
    }

    // One that the store does not tell of, and a picture message with no address, is in none of them.
    private suspend fun headers(stubs: List<MessageStub>): Map<MessageRef, StoredMessage> {
        val answer = sources.store.readParties(stubs.map { it.ref }) as? StoreAnswer.Rows
        return answer
            ?.value
            .orEmpty()
            .filter { it.ref.kind == MessageKind.SMS || it.parties.isNotEmpty() }
            .associateBy { it.ref }
    }

    private suspend fun ways(
        header: StoredMessage,
        note: MessageDecisionRow?,
        decisions: DecisionSnapshot?,
        keys: KeyMaker,
        countries: CountryOfSim,
    ): List<MessageRow> =
        (listOf(null) + listOfNotNull(note?.copy(exactPrint = NO_PRINTS.exact)))
            .map { standIn(header, NO_PRINTS, it, decisions, keys, countries) }

    private fun sort(
        ref: MessageRef,
        ways: List<MessageRow>,
        whole: MutableList<MessageRef>,
        sides: MutableList<ListEntry>,
        showing: MutableList<Candidate>,
    ) {
        if (ways.none { it.placement in spec.places && (spec.chatKey == null || it.chatKey == spec.chatKey) }) return
        val row = ways.first()
        if (spec.listPlace == null || ways.any { it.chatKey != row.chatKey }) {
            whole += ref
        } else if (!isSettled(row.chatKey, row.listDateMs)) {
            val isAgreed = ways.all { it.placement == row.placement }
            // A message with no row is of no tab, and one of the other side shows nothing here.
            if (isAgreed && (spec.category != null || row.placement != spec.listPlace)) {
                sides += ListEntry(ref, row.listDateMs, row.chatKey, row.placement, null)
            } else {
                showing += Candidate(ref, row.chatKey, row.listDateMs)
            }
        }
    }

    // Of each chat only its newest is needed, and none that a newer one of the other side overrules.
    private fun grouped(
        whole: MutableList<MessageRef>,
        sides: List<ListEntry>,
        showing: List<Candidate>,
    ): Triage {
        val overruled =
            sides.groupBy { it.chatKey }.mapValues { (_, entries) -> entries.maxOf { it.listDateMs } }
        val behind = mutableListOf<Behind>()
        showing
            .filter { it.listDateMs >= (overruled[it.chatKey] ?: Long.MIN_VALUE) }
            .groupBy { it.chatKey }
            .forEach { (chatKey, ofChat) ->
                val newestFirst = ofChat.sortedWith(NEWEST_CANDIDATE)
                whole += newestFirst.first().ref
                behind += Behind(newestFirst.first().ref, chatKey, newestFirst.drop(1).map { it.ref })
            }
        return Triage(whole, behind, sides)
    }
}
