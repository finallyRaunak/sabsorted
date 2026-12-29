// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The messages an act is about, as Android's store holds them now (DATA-10).

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.Countries

/** Which messages can be of a chat, told without reading their text. */
internal class ChatCandidates(
    private val databases: DatabaseAccess,
    private val store: MessageStore,
    private val countries: Countries,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    /**
     * Those of [refs] that can be of the chat by who they are from or to: also each that this does not tell.
     * Null when user.db cannot say which country was noted for one.
     */
    suspend fun of(
        refs: List<MessageRef>,
        chatKey: String,
    ): List<MessageRef>? {
        if (refs.isEmpty()) return emptyList()
        val answer = store.readParties(refs) as? StoreAnswer.Rows
        // A picture message with no address may be one whose addresses are still to be written.
        val headers =
            answer
                ?.value
                .orEmpty()
                .filter { it.ref.kind == MessageKind.SMS || it.parties.isNotEmpty() }
                .associateBy { it.ref }
        return notedCountries(headers.keys)?.let { noted ->
            val keys = KeyMaker(formatter, ownNumbers())
            val countryOf = countries.remembering()
            refs.filter { ref ->
                val header = headers[ref] ?: return@filter true
                val sim = countryOf.ofSim(header.subId)
                // The note may be of another message, so both ways are tried.
                keys.chatKey(header, sim) == chatKey ||
                    noted[ref]?.let { keys.chatKey(header, it) == chatKey } == true
            }
        }
    }

    private suspend fun notedCountries(refs: Collection<MessageRef>): Map<MessageRef, String?>? =
        databases
            .user { user ->
                refs.groupBy { it.kind }.flatMap { (kind, ofKind) -> user.dao().notesAt(kind, ofKind.map { it.id }) }
            }?.associate { MessageRef(it.kind, checkNotNull(it.providerId)) to it.country }
}
