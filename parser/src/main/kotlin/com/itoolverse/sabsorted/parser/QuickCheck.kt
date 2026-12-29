// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The check for a code that runs before full sorting, so that no alert waits for it (RULE-17, ALERT-4).

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.brand.BrandDirectory
import com.itoolverse.sabsorted.parser.money.hasMovementWording
import com.itoolverse.sabsorted.parser.otp.findCodes
import com.itoolverse.sabsorted.parser.sender.SenderName
import com.itoolverse.sabsorted.parser.sender.readSender
import com.itoolverse.sabsorted.parser.text.MessageText
import java.time.Instant
import java.time.ZoneId

/** The alert channels of ALERT-4. */
enum class AlertChannel { CODES, SPAM, OFFERS, PEOPLE, MONEY, ORDERS, OTHER }

/**
 * What the quick check found. To tell which message that was, it holds the message text: keep it only until
 * that message is sorted, and never store it or pass it on.
 */
class QuickCheck(
    val codes: CodeResult,
    val channel: AlertChannel,
    val failed: Boolean,
) {
    // Compared in full, as two texts can share a hash code. Not part of any `toString`.
    private var madeFrom: Source? = null

    internal fun madeFrom(
        body: String,
        receivedAt: Instant,
        zone: ZoneId,
    ): QuickCheck = apply { madeFrom = Source(body, receivedAt, zone) }

    internal fun isOf(message: IncomingMessage): Boolean =
        madeFrom?.let {
            it.receivedAt == message.receivedAt && it.zone == message.zone && it.body == message.body
        } == true

    private class Source(
        val body: String,
        val receivedAt: Instant,
        val zone: ZoneId,
    )
}

/** [brands] is null while the list is not loaded: the quick check never waits for it. */
@Suppress("LongParameterList") // What the caller of the quick check gives, and the list.
internal fun checkQuickly(
    sender: String?,
    body: String,
    receivedAt: Instant,
    zone: ZoneId,
    coveredBySenderRule: Boolean,
    brands: BrandDirectory?,
): QuickCheck =
    neverThrowing({ failedCheck(sender, coveredBySenderRule) }) {
        val text = MessageText.of(body)
        val codes = findCodes(text, receivedAt, zone)
        val name = readSender(sender)
        val channel =
            when {
                codes.isProtected -> AlertChannel.CODES
                coveredBySenderRule -> AlertChannel.SPAM
                name.type == MessageType.PROMOTIONAL && !hasMovementWording(text) -> AlertChannel.OFFERS
                else -> channelOfSender(name, brands)
            }
        QuickCheck(codes, channel, failed = false).madeFrom(body, receivedAt, zone)
    }

private fun failedCheck(
    sender: String?,
    coveredBySenderRule: Boolean,
): QuickCheck {
    val name = readSender(sender)
    val channel =
        when {
            coveredBySenderRule -> AlertChannel.SPAM
            name.type == MessageType.PROMOTIONAL -> AlertChannel.OFFERS
            else -> channelOfSender(name, brands = null)
        }
    return QuickCheck(CodeResult(emptyList(), false, null), channel, failed = true)
}

private fun channelOfSender(
    name: SenderName,
    brands: BrandDirectory?,
): AlertChannel =
    when {
        name.kind == SenderKind.PHONE_NUMBER -> {
            AlertChannel.PEOPLE
        }

        else -> {
            when (brands?.match(name)?.category) {
                Category.MONEY -> AlertChannel.MONEY
                Category.ORDERS -> AlertChannel.ORDERS
                else -> AlertChannel.OTHER
            }
        }
    }

// A broken message must never stop an alert or lose a result. A regular expression that runs out of
// stack is an Error, and is caught for the same reason.
@Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote the message.
internal inline fun <T> neverThrowing(
    otherwise: () -> T,
    work: () -> T,
): T =
    try {
        work()
    } catch (ignored: Exception) {
        otherwise()
    } catch (ignored: StackOverflowError) {
        otherwise()
    }
