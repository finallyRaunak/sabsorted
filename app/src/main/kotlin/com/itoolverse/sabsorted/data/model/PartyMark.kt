// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A short mark of who a message is from or to, to tell without its text that an id holds other parties.

package com.itoolverse.sabsorted.data.model

private const val FNV_OFFSET = -3750763034362895579L
private const val FNV_PRIME = 1099511628211L

/** The same for the same parties in any order. FNV-1a, 64 bits, over each role and address. */
fun partyMarkOf(parties: List<Party>): Long =
    parties
        .map { "${it.role.ordinal}:${it.address.length}:${it.address}" }
        .sorted()
        .fold(FNV_OFFSET) { mark, party -> party.fold(mark) { at, char -> (at xor char.code.toLong()) * FNV_PRIME } }
