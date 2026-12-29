// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.parser.Warning

/** How the warning columns of a row are written: each name with a comma after it. */
fun warningsText(warnings: Set<Warning>): String = warnings.sorted().joinToString("") { "${it.name}," }

fun warningsFrom(text: String): Set<Warning> =
    text.split(',').mapNotNullTo(mutableSetOf()) { name -> Warning.entries.firstOrNull { it.name == name } }
