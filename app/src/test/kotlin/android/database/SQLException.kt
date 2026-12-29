// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package android.database

/**
 * Stands in for Android's class of this name in unit tests. The one in the SDK's stub library drops its
 * message, and with it the SQLite error code that tells damage from a full disk.
 */
open class SQLException(
    message: String? = null,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {
    constructor(message: String?) : this(message, null)
}
