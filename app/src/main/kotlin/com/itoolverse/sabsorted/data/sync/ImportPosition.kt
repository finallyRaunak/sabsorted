// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// How far the first import is, as it is kept in sync_state.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.store.StorePosition

private const val NONE = "-"
private const val SEPARATOR = " "
private const val WITHIN = ","

/** Times and ids only. */
internal fun positionText(position: StorePosition): String =
    listOf(position.sms, position.mms).joinToString(SEPARATOR) { at ->
        at?.let { "${it.dateMs}$WITHIN${it.id}" } ?: NONE
    }

/** The start for null and for text that cannot be read: rows that are there already are written over. */
internal fun positionFrom(text: String?): StorePosition {
    val parts = text?.split(SEPARATOR).orEmpty()

    fun at(index: Int): StorePosition.At? {
        val values =
            parts
                .getOrNull(index)
                ?.split(WITHIN)
                .orEmpty()
                .mapNotNull(String::toLongOrNull)
        return if (values.size == 2) StorePosition.At(values[0], values[1]) else null
    }
    return StorePosition(at(0), at(1))
}
