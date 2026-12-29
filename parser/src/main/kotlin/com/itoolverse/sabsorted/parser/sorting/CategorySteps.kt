// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Steps 8 to 24 of RULE-15, in their order. The first that matches wins.
@file:Suppress("MatchingDeclarationName") // Named for the steps; the class is only what they return.

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Evidence
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.parser.Moves
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.otp.CodeWords
import com.itoolverse.sabsorted.parser.text.Match
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.wordsBetween

internal class CategoryDecision(
    val category: Category,
    val reason: Reason,
    val evidence: Evidence = Evidence(),
)

/** Steps 8 and 9: what the person chose. */
internal fun movedCategory(moves: Moves): CategoryDecision? =
    // 8
    moves.message?.let { CategoryDecision(it, Reason.USER_MOVED_MESSAGE) }
        // 9
        ?: moves.sender?.let { CategoryDecision(it, Reason.USER_MOVED_SENDER) }

/** Step 10, which the caller reaches only when the finders did not finish. */
internal val SORTING_FAILED = CategoryDecision(Category.GENERAL, Reason.SORTING_FAILED)

/** Steps 11 to 24. */
internal fun categoryByRules(
    found: Findings,
    facts: SenderFacts,
): CategoryDecision =
    // 11 to 15
    aboutContactsCodesAndMoney(found, facts)
        // 16 to 18
        ?: aboutOrders(found)
        // 19 to 24
        ?: bySender(found)

private fun aboutContactsCodesAndMoney(
    found: Findings,
    facts: SenderFacts,
): CategoryDecision? {
    val text = found.text
    val bill = found.bill
    return when {
        // 11
        facts.savedContact == Known.YES -> {
            CategoryDecision(Category.PEOPLE, Reason.SAVED_CONTACT)
        }

        // 12
        found.codes.codes.isNotEmpty() -> {
            CategoryDecision(Category.OTP, Reason.OTP_FOUND, Evidence(codeWords(found)))
        }

        // 13
        found.refund != null -> {
            said(text, found.refund, Category.ORDERS, Reason.REFUND_UPDATE)
        }

        // 14
        found.movement != null -> {
            said(text, found.movement.word, Category.MONEY, Reason.MONEY_MOVED)
        }

        // 15
        bill != null -> {
            CategoryDecision(
                Category.MONEY,
                Reason.BILL_DUE,
                Evidence(words = quote(text, bill.dueWord), bill = bill.kind),
            )
        }

        else -> {
            null
        }
    }
}

private fun aboutOrders(found: Findings): CategoryDecision? {
    // 16
    val travel = found.travel?.let { said(found.text, it, Category.ORDERS, Reason.TRAVEL_UPDATE) }
    // 17
    val delivery = found.delivery?.let { said(found.text, it.words, Category.ORDERS, Reason.DELIVERY_UPDATE) }
    // 18
    val order = found.order?.let { said(found.text, it, Category.ORDERS, Reason.ORDER_UPDATE) }
    return travel ?: delivery ?: order
}

private fun bySender(found: Findings): CategoryDecision {
    val sender = found.sender
    val listed = found.brand?.category
    val offer = found.offer?.takeIf { sender.kind != SenderKind.PHONE_NUMBER && !found.movementWording }
    return when {
        // 19
        sender.type == MessageType.GOVERNMENT -> CategoryDecision(Category.GENERAL, Reason.ENDING_GOVERNMENT)

        // 20
        sender.type == MessageType.PROMOTIONAL -> CategoryDecision(Category.OFFERS, Reason.ENDING_PROMOTIONAL)

        // 21
        offer != null -> said(found.text, offer, Category.OFFERS, Reason.OFFER_WORDS)

        // 22
        listed != null -> CategoryDecision(listed, Reason.SENDER_IN_LIST)

        // 23
        sender.kind == SenderKind.PHONE_NUMBER -> CategoryDecision(Category.PEOPLE, Reason.PERSON_NUMBER)

        // 24
        else -> CategoryDecision(Category.GENERAL, Reason.NOTHING_MATCHED)
    }
}

private fun said(
    text: MessageText,
    words: Match,
    category: Category,
    reason: Reason,
) = CategoryDecision(category, reason, Evidence(quote(text, words)))

private fun quote(
    text: MessageText,
    words: Match,
): String = text.cased.substring(text.words[words.first].start, text.words[words.last].end)

/** The code word nearest the first code, or the first of the message when the code is written apart. */
private fun codeWords(found: Findings): String? {
    val text = found.text
    val value =
        found.codes.codes
            .first()
            .value
    val at = text.words.indexOfFirst { value in it.cased }
    val words = CodeWords(text).all.sortedBy { it.warned }
    val nearest = if (at < 0) words.firstOrNull() else words.minByOrNull { wordsBetween(it.match, Match(at, at)) }
    return nearest?.let { quote(text, it.match) }
}
