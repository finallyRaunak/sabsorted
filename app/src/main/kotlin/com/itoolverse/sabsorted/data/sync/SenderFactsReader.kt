// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.lastTen
import com.itoolverse.sabsorted.data.store.ContactBook
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer

/** What is known about senders: contacts, and whom the person has written to (DATA-41, RULE-40). */
class SenderFactsReader(
    private val contacts: ContactBook,
    private val store: MessageStore,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    /** As they are now. One lookup serves one page of messages. */
    suspend fun read(): SenderLookup {
        val saved = contacts.all()
        val written = (store.writtenTo() as? StoreAnswer.Rows)?.value
        return SenderLookup(
            KeyMaker(formatter, ownNumbers()),
            saved,
            saved?.mapNotNullTo(mutableSetOf()) { lastTen(it.number) },
            written?.mapNotNullTo(mutableSetOf(), ::lastTen),
        )
    }
}
