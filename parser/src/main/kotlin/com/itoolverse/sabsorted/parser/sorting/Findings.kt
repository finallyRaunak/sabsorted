// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What the finders read in one message. No step is decided here.

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.brand.BrandMatch
import com.itoolverse.sabsorted.parser.category.Delivery
import com.itoolverse.sabsorted.parser.category.findDelivery
import com.itoolverse.sabsorted.parser.category.findOffer
import com.itoolverse.sabsorted.parser.category.findOrder
import com.itoolverse.sabsorted.parser.category.findRefund
import com.itoolverse.sabsorted.parser.category.findTravel
import com.itoolverse.sabsorted.parser.category.hasReference
import com.itoolverse.sabsorted.parser.money.Bill
import com.itoolverse.sabsorted.parser.money.Movement
import com.itoolverse.sabsorted.parser.money.findBill
import com.itoolverse.sabsorted.parser.money.findMovement
import com.itoolverse.sabsorted.parser.money.hasMovementWording
import com.itoolverse.sabsorted.parser.sender.SenderName
import com.itoolverse.sabsorted.parser.spam.SpamHit
import com.itoolverse.sabsorted.parser.spam.Stop
import com.itoolverse.sabsorted.parser.spam.findPattern
import com.itoolverse.sabsorted.parser.spam.stopsIn
import com.itoolverse.sabsorted.parser.text.DateHit
import com.itoolverse.sabsorted.parser.text.Link
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.callBackNumbersIn
import com.itoolverse.sabsorted.parser.text.datesIn
import com.itoolverse.sabsorted.parser.text.linksIn
import java.time.LocalDate

@Suppress("LongParameterList") // One value for each finder.
internal class Findings(
    val text: MessageText,
    val sender: SenderName,
    val codes: CodeResult,
    val links: List<Link>,
    val pattern: SpamHit?,
    val brand: BrandMatch?,
    val namesBrand: Boolean,
    val movement: Movement?,
    val movementWording: Boolean,
    val dates: List<DateHit>,
    val bill: Bill?,
    val refund: Match?,
    val travel: Match?,
    val delivery: Delivery?,
    val order: Match?,
    val offer: Match?,
)

// A question, or a writer who speaks of themselves or to a relative. `we` is not among them: a shop says it too.
private val TALK = setOf(Stop.QUESTION, Stop.SPEAKER, Stop.FAMILY)

/**
 * Under `-P` a bill, a trip, a delivery and an order count only with what RULE-16 asks for. From a phone
 * number, a bill, a delivery and an order do not count in a friend's talk.
 */
@Suppress("LongParameterList") // What the finders take, and the clock.
internal fun readFindings(
    text: MessageText,
    sender: SenderName,
    codes: CodeResult,
    brands: BrandDirectory,
    arrival: LocalDate,
    limit: TimeLimit,
): Findings {
    val kind = sender.kind
    val promotional = sender.type == MessageType.PROMOTIONAL
    val referenced = !promotional || limit.step { hasReference(text) }
    val links = limit.step { linksIn(text) }
    val numbers = limit.step { callBackNumbersIn(text) }
    val movement = limit.step { findMovement(text, kind) }
    val dates = limit.step { datesIn(text, arrival) }
    val talk = kind == SenderKind.PHONE_NUMBER && limit.step { stopsIn(text) }.any(TALK::contains)
    return Findings(
        text = text,
        sender = sender,
        codes = codes,
        links = links,
        pattern = limit.step { findPattern(text, links, numbers.isNotEmpty()) },
        brand = limit.step { brands.match(sender) },
        namesBrand = limit.step { brands.namedIn(text) },
        movement = movement,
        movementWording = limit.step { hasMovementWording(text) },
        dates = dates,
        bill =
            limit.step { findBill(text, kind, dates) }?.takeIf {
                !talk && (!promotional || (it.amount != null && it.dueDate != null))
            },
        refund = limit.step { findRefund(text, movement, kind) },
        travel = limit.step { findTravel(text, kind) }?.takeIf { referenced },
        delivery = limit.step { findDelivery(text, kind) }?.takeIf { referenced && !talk },
        order = limit.step { findOrder(text, kind) }?.takeIf { referenced && !talk },
        offer = limit.step { findOffer(text) },
    )
}
