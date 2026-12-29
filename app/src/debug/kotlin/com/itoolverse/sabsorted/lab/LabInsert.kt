// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.net.Uri

internal fun rowId(lastSegment: String?): Long = lastSegment?.toLongOrNull()?.takeIf { it > 0 } ?: 0

/**
 * The id of the row an insert into Android's message store wrote, or 0 when it was refused.
 * A refusal, such as after the SMS role has moved, still answers with a URI: one ending in 0.
 */
fun insertedId(uri: Uri?): Long = rowId(uri?.lastPathSegment)

/** Runs [insert] and returns [insertedId] of its answer. An insert that throws was refused too. */
fun insertRow(insert: () -> Uri?): Long = runCatching { insertedId(insert()) }.getOrDefault(0)
