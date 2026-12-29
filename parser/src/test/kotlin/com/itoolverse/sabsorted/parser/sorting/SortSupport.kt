// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.EarlierResult
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.PersonDecisions
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.brand.Brand
import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.brand.SenderCode
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import java.time.Instant
import java.time.ZoneId

internal val ARRIVAL: Instant = Instant.parse("2026-11-10T06:30:00Z")
internal val ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

internal val PHONE = phoneSender(n = 7)
internal const val SERVICE = "AX-NILACO-S"
internal const val PROMO = "AX-NILACO-P"
internal const val GOVERNMENT = "AX-JANSEV-G"
internal const val LISTED = "AX-NILABK-S"

internal val STRANGER = SenderFacts(savedContact = Known.NO, nearContact = Known.NO, wroteTo = Known.NO)
internal val CONTACT = SenderFacts(savedContact = Known.YES, contactName = "Asha")

internal val LIST =
    BrandDirectory(
        listOf(Brand("nila", "Nila Bank", emptyList())),
        listOf(SenderCode("NILABK", "nila", Category.MONEY, "https://nila.example")),
    )

/** A clock that stands still, so that a slow machine never turns a result into a failed one. */
internal val sorter = MessageSorter(LIST) { 0L }

internal fun message(
    sender: String?,
    body: String,
) = IncomingMessage(sender, body, ARRIVAL, ZONE)

internal fun sorted(
    sender: String?,
    body: String,
    facts: SenderFacts = STRANGER,
    decisions: PersonDecisions = PersonDecisions(),
    earlier: EarlierResult? = null,
): SortResult = sorter.sort(message(sender, body), facts, decisions, earlier = earlier)
