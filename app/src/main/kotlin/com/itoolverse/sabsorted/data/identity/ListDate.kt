// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

internal const val LATE_MS = 24 * 60 * 60 * 1_000L

/**
 * The time a message is listed at. The store's date, unless the sending date is more than 24 hours later,
 * as when the phone's clock was far behind on arrival.
 */
fun listDateOf(
    dateMs: Long,
    dateSentMs: Long?,
): Long = if (dateSentMs != null && dateSentMs - dateMs > LATE_MS) dateSentMs else dateMs
