// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.settings.PhoneStateUnavailable

/**
 * [known] for what only shows messages. While the file that holds the numbers cannot be read, they are
 * [OwnNumbers.isUnknown] for that read: a row or note that fits a picture message with some of its own addresses
 * left out still counts, and no list is lost. One with neither shows as not sorted. Nothing is held, so the next
 * read asks again. What writes keys, prints, notes or rows asks [known] itself, and fails.
 */
internal fun forReading(known: suspend () -> OwnNumbers): suspend () -> OwnNumbers =
    {
        try {
            known()
        } catch (ignored: PhoneStateUnavailable) {
            OwnNumbers(isUnknown = true)
        }
    }
