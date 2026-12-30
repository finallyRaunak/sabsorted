// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.db.SameDatabases
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.decisions.warningsFrom
import com.itoolverse.sabsorted.data.derived.KnownContactRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.lastTen
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.store.ContactBook
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.parser.Warning

/**
 * What a sender is taken for depends on the contacts and on whom the person has written to (RULE-50). When
 * either changes, the messages of that sender are marked stale, to be sorted again.
 */
class ContactChanges(
    private val book: ContactBook,
    private val databases: DatabaseAccess,
    private val lock: WriterLock,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    private val cleaner = IndexCleaner(databases)

    /**
     * Compares the contacts with those kept, and marks anew whose names were missed. Contacts that cannot be
     * read change nothing, unless access to them was withdrawn.
     */
    suspend fun run() {
        // What was compared with one derived.db is not saved in another.
        compare(SameDatabases(databases))
    }

    /**
     * When the person has taken contacts access away, the names kept are removed, and the index is cleaned of
     * them at once (DATA-25). It reads neither the store nor a message, so that it also works without the SMS
     * role. A clean that a death or a reader cut short is made at the next call.
     */
    suspend fun forgetIfWithdrawn() {
        if (book.isAllowed()) return
        lock.withLock {
            databases.requireDerived { it.dao().forgetContacts() }
            cleaner.run()
        }
    }

    private suspend fun compare(files: DatabaseAccess) {
        val saved = book.all() ?: return forgetIfWithdrawn()
        if (files.requireDerived { it.dao().state(SyncKey.NAMES_FORGOTTEN) } != null) {
            lock.withLock { files.requireDerived { it.dao().namesAllowed() } }
        }
        val keys = KeyMaker(formatter, ownNumbers())
        val now =
            saved.mapNotNullTo(mutableSetOf()) { contact ->
                keys.senderKey(contact.number, null)?.let { it.value to contact.name }
            }
        val kept = files.requireDerived { it.dao().knownContacts() }
        val known = kept.mapTo(mutableSetOf()) { it.senderKey to it.name }
        // Rows were written while contacts could not be read: every contact's name may be missing from some.
        val missed = files.requireDerived { it.dao().state(SyncKey.CONTACTS_MISSED) }
        val changed = ((now - known) + (known - now)).mapTo(mutableSetOf()) { it.first }
        if (missed != null) now.forEach { changed += it.first }
        if (changed.isEmpty() && missed == null) return
        if (changed.isNotEmpty()) markStale(files, changed)
        // Kept last, so that after a death the change is found again.
        lock.withLock {
            files.requireDerived { derived ->
                derived.dao().replaceContacts(now.map { KnownContactRow(it.first, it.second) })
                // A name that went leaves the file with the next clean, not with one for each change.
                if ((known - now).isNotEmpty()) derived.dao().putState(SyncKey.INDEX_CLEANUP_DUE, true.toString())
                // Not when more rows were written without names meanwhile.
                if (derived.dao().state(SyncKey.CONTACTS_MISSED) == missed) derived.dao().contactsFound()
            }
        }
    }

    private suspend fun markStale(
        files: DatabaseAccess,
        changed: Set<String>,
    ) {
        val senders = sendersLike(files, changed).chunked(PAGE)
        // Messages the person sent, and groups, have no sender key, and their words hold the name too.
        val chats = chatsWith(files, changed).chunked(PAGE)
        // Also with no rows to mark: the call is counted, and a running import reads the contacts again.
        repeat(maxOf(senders.size, chats.size, 1)) { page ->
            lock.withLock {
                val ofSenders = senders.getOrElse(page) { emptyList() }
                files.requireDerived { it.dao().markStale(ofSenders, chats.getOrElse(page) { emptyList() }) }
            }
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
        try {
            val marked = sendersLike(databases, theirs).filter { isMarked(it) }
            marked.chunked(PAGE).forEach { page ->
                lock.withLock { databases.requireDerived { it.dao().markStale(page) } }
            }
        } catch (ignored: DatabaseUnavailable) {
            // The message is written all the same: the archive marks of its chat do not wait for derived.db.
        }
    }

    // The senders with rows that are one of [keys], or share the last 10 digits with one, in whatever country.
    private suspend fun sendersLike(
        files: DatabaseAccess,
        keys: Set<String>,
    ): List<String> =
        matching(keys, { after -> files.requireDerived { it.dao().senderKeysAfter(after, PAGE) } }) { listOf(it) }

    // The chats with rows in which one of [keys] takes part: a chat key has one party to a line.
    private suspend fun chatsWith(
        files: DatabaseAccess,
        keys: Set<String>,
    ): List<String> =
        matching(keys, { after -> files.requireDerived { it.dao().chatKeysAfter(after, PAGE) } }) { it.split('\n') }

    private suspend fun matching(
        keys: Set<String>,
        pageAfter: suspend (String) -> List<String>,
        parties: (String) -> List<String>,
    ): List<String> {
        val digits = keys.mapNotNullTo(mutableSetOf(), ::digitsOf)
        val found = mutableListOf<String>()
        var after = ""
        do {
            val page = pageAfter(after)
            found +=
                page.filter { one ->
                    parties(one).any { it in keys || digitsOf(it)?.let(digits::contains) == true }
                }
            after = page.lastOrNull() ?: after
        } while (page.size == PAGE)
        return found
    }

    private fun digitsOf(key: String) = lastTen(key.substringAfter(':'))

    private suspend fun isMarked(senderKey: String): Boolean {
        var after = 0L
        do {
            val rows = databases.requireDerived { it.dao().rowsWithSender(senderKey, after, PAGE) }
            if (rows.any { Warning.POSSIBLE_SCAM in warningsFrom(it.warnings) }) return true
            after = rows.lastOrNull()?.rowId ?: after
        } while (rows.size == PAGE)
        return false
    }
}
