// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.data.store.ContactBook
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.store.SmsAccess
import java.time.ZoneId

private const val NATIONAL_DIGITS = 10

/** Everything else asked of the phone, with values a test sets. */
class FakePhone :
    SmsAccess,
    ContactBook,
    NumberFormatter,
    SimCards,
    PhoneClock {
    var ready = true

    /** Null when contacts cannot be read. */
    var contacts: List<Contact>? = emptyList()

    /** False as after the permission was taken away. */
    var contactsAllowed = true

    var contactReads = 0

    /** How many of the next reads of the contacts throw. */
    var contactFailures = 0
    var countryAsks = 0

    /** Runs when the contacts are read. */
    var onContactsRead: () -> Unit = {}

    /** The country of each SIM, by subscription id. */
    var countries: Map<Int, String> = emptyMap()

    /** False as when the phone cannot be asked about its SIMs. */
    var simsKnown = true

    var now = MADE_UP_TIME
    var timeZone: ZoneId = ZoneId.of("Asia/Kolkata")

    private val prefixes = mapOf("IN" to "+91", "GB" to "+44")

    override fun isReady() = ready

    override suspend fun all(): List<Contact>? {
        contactReads++
        onContactsRead()
        check(contactFailures-- <= 0) { "made-up failure" }
        return contacts.takeIf { contactsAllowed }
    }

    override fun isAllowed() = contactsAllowed

    override fun toE164(
        number: String,
        countryIso: String,
    ): String? {
        val valid = number.length == NATIONAL_DIGITS && number.all { it in '0'..'9' }
        return prefixes[countryIso]?.takeIf { valid }?.plus(number)
    }

    override suspend fun countryOf(subId: Int?) = countries[subId].also { countryAsks++ }

    override suspend fun anyAbroad() = if (simsKnown) countries.values.any { it != "IN" } else null

    override fun nowMs() = now

    override fun zone() = timeZone
}
