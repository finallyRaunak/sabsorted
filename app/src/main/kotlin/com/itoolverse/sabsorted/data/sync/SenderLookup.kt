// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.lastTen
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.SenderFacts

/**
 * [contacts] is null when they cannot be read, and so are the sets of last digits made from what cannot be
 * read. Holds numbers and names, so it shows nothing of itself.
 */
class SenderLookup(
    private val keys: KeyMaker,
    private val contacts: List<Contact>?,
    private val contactDigits: Set<String>?,
    private val writtenDigits: Set<String>?,
    /** The written-to numbers were read before this lookup was made, and may miss the latest. */
    val writtenKept: Boolean = false,
) {
    val hasContacts get() = contacts != null

    // A contact's number is read with the message's country, so there is one map for each.
    private val names = mutableMapOf<String?, Map<String, String>>()

    fun factsOf(
        sender: String?,
        country: String?,
    ): SenderFacts {
        val digits = sender?.let(::lastTen)
        return SenderFacts(
            savedContact = if (contacts == null) Known.UNKNOWN else known(nameOf(sender, country) != null),
            nearContact = contactDigits?.let { known(digits in it) } ?: Known.UNKNOWN,
            // The written-to set takes no null.
            wroteTo = writtenDigits?.let { known(digits != null && digits in it) } ?: Known.UNKNOWN,
        )
    }

    fun hasWrittenTo(sender: String?): Boolean {
        val digits = sender?.let(::lastTen) ?: return false
        return writtenDigits?.contains(digits) == true
    }

    /** The name of the contact with exactly this key. */
    fun nameOf(
        address: String?,
        country: String?,
    ): String? {
        val key = keys.senderKey(address, country)?.value ?: return null
        return names.getOrPut(country) { namesIn(country) }[key]
    }

    private fun namesIn(country: String?): Map<String, String> =
        contacts
            .orEmpty()
            .mapNotNull { contact -> keys.senderKey(contact.number, country)?.let { it.value to contact.name } }
            .toMap()

    private fun known(yes: Boolean) = if (yes) Known.YES else Known.NO

    override fun toString() = "SenderLookup(content hidden)"
}
