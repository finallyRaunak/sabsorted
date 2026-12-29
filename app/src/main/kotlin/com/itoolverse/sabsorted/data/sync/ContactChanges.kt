// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.decisions.warningsFrom
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.KnownContactRow
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.lastTen
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.ContactBook
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.parser.Warning

/**
 * What a sender is taken for depends on the contacts and on whom the person has written to (RULE-50). When
 * either changes, the messages of that sender are marked stale, to be sorted again.
 */
class ContactChanges(
    private val book: ContactBook,
    private val derived: DerivedDatabase,
    private val lock: WriterLock,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    /** Compares the contacts with those kept. Contacts that cannot be read change nothing. */
    suspend fun run() {
        val saved = book.all() ?: return
        val keys = KeyMaker(formatter, ownNumbers())
        val now =
            saved.mapNotNullTo(mutableSetOf()) { contact ->
                keys.senderKey(contact.number, null)?.let { it.value to contact.name }
            }
        val known = derived.dao().knownContacts().mapTo(mutableSetOf()) { it.senderKey to it.name }
        val changed = ((now - known) + (known - now)).mapTo(mutableSetOf()) { it.first }
        if (changed.isEmpty()) return
        // Also with no rows to mark: the call is counted, and a running import reads the contacts again.
        val senders = sendersLike(changed)
        senders.chunked(PAGE).ifEmpty { listOf(emptyList()) }.forEach { page ->
            lock.withLock { derived.dao().markStale(page) }
        }
        // Kept last, so that after a death the change is found again.
        lock.withLock {
            derived.dao().replaceContacts(now.map { KnownContactRow(it.first, it.second) })
        }
    }

    /**
     * For messages that are about to be written. Of those the person sent: the marked messages of whom they
     * went to become stale, as a number written to is not marked.
     */
    suspend fun wroteTo(messages: List<StoredMessage>) {
        val own = ownNumbers()
        val to =
            messages
                .filter { !it.box.isIncoming && it.box != MessageBox.DRAFT }
                .flatMap { message -> message.parties.filter { it.role != PartyRole.FROM } }
                .mapNotNullTo(mutableSetOf()) { party -> party.address.takeUnless(own::isOwn) }
        if (to.isEmpty()) return
        val keys = KeyMaker(formatter, own)
        val theirs = to.mapNotNullTo(mutableSetOf()) { keys.senderKey(it, null)?.value }
        val marked = sendersLike(theirs).filter { isMarked(it) }
        marked.chunked(PAGE).forEach { page -> lock.withLock { derived.dao().markStale(page) } }
    }

    // The senders with rows that are one of [keys], or share the last 10 digits with one, in whatever country.
    private suspend fun sendersLike(keys: Set<String>): List<String> {
        val digits = keys.mapNotNullTo(mutableSetOf(), ::digitsOf)
        val found = mutableListOf<String>()
        var after = ""
        do {
            val page = derived.dao().senderKeysAfter(after, PAGE)
            found += page.filter { it in keys || digitsOf(it)?.let(digits::contains) == true }
            after = page.lastOrNull() ?: after
        } while (page.size == PAGE)
        return found
    }

    private fun digitsOf(key: String) = lastTen(key.substringAfter(':'))

    private suspend fun isMarked(senderKey: String): Boolean {
        var after = 0L
        do {
            val rows = derived.dao().rowsWithSender(senderKey, after, PAGE)
            if (rows.any { Warning.POSSIBLE_SCAM in warningsFrom(it.warnings) }) return true
            after = rows.lastOrNull()?.rowId ?: after
        } while (rows.size == PAGE)
        return false
    }
}
