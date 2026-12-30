// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What else is asked of the phone, each behind an interface so that logic tests need no Android.

package com.itoolverse.sabsorted.data.store

import java.time.ZoneId

/** The role and permission of the SMS app. Asked anew each time, never remembered. */
interface SmsAccess {
    fun isReady(): Boolean
}

class Contact(
    val number: String,
    val name: String,
)

interface ContactBook {
    /** Null when contacts cannot be read, which is not the same as having none. */
    suspend fun all(): List<Contact>?

    /** False only when the person has not allowed it: a read that fails while it is allowed says nothing. */
    fun isAllowed(): Boolean
}

interface NumberFormatter {
    /** The number in full international form, or null when it is not valid for [countryIso]. */
    fun toE164(
        number: String,
        countryIso: String,
    ): String?
}

interface SimCards {
    /** Two capital letters, or null when the SIM is unknown or names no country. */
    suspend fun countryOf(subId: Int?): String?

    /**
     * Whether any SIM in this phone is set to a country other than India. Null when that cannot be known, so
     * that the last known answer is kept.
     */
    suspend fun anyAbroad(): Boolean?
}

interface PhoneClock {
    fun nowMs(): Long

    fun zone(): ZoneId
}
