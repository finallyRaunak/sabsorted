// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

/** The result code of a part the network accepted: `Activity.RESULT_OK`. */
const val RESULT_ACCEPTED = -1

enum class SendState { DRAFT, UNDO_WAIT, SENDING, SENT, DELIVERED, FAILED, UNKNOWN }

enum class DeliveryResult { UNKNOWN, PENDING, DELIVERED, NOT_DELIVERED }

/** Why a send is not where it should be. Logged as its ordinal, so new ones go at the end. */
enum class Reason {
    NONE,
    ROLE,
    NO_SIM,
    SIM_GONE,
    BOX,
    STORE,
    LATE,
    ROW_REFUSED,
    SEND_THREW,
    DIED,
    TIMEOUT,
    REBOOT,
    NETWORK,
    NUMBER,
    NOT_ALLOWED,
    UNKNOWN_RESULT,
    LOST,
}

/** What is known of one part of one attempt. A null [result] has not arrived. */
data class PartResult(
    val attempt: Int,
    val part: Int,
    val result: Int? = null,
    val delivery: DeliveryResult = DeliveryResult.UNKNOWN,
)

fun stateOf(
    parts: List<PartResult>,
    attempt: Int,
): SendState {
    val attempts = parts.groupBy { it.attempt }.values
    val current = parts.filter { it.attempt == attempt }
    return when {
        attempts.any { each -> each.all { it.delivery == DeliveryResult.DELIVERED } } -> SendState.DELIVERED

        // An earlier try that got through wins over a later one that failed.
        attempts.any { each -> each.all { it.accepted() } } -> SendState.SENT

        current.isEmpty() -> SendState.UNKNOWN

        current.any { !it.accepted() && it.result == null } -> SendState.SENDING

        // Not while any attempt has a part that may have gone.
        parts.none { it.accepted() || it.result == null } -> SendState.FAILED

        else -> SendState.UNKNOWN
    }
}

/** A delivery report of any kind also says that the network took the part. */
private fun PartResult.accepted() = result == RESULT_ACCEPTED || delivery != DeliveryResult.UNKNOWN

private const val STILL_TRYING = 32
private const val GIVEN_UP = 64
private const val LARGEST_GSM_STATUS = 0xFF
private const val CDMA_CLASS_SHIFT = 24
private const val CDMA_CLASS_BITS = 0x3
private const val CDMA_NO_ERROR = 0
private const val CDMA_TEMPORARY = 2

/**
 * Reads `SmsMessage.getStatus()` of a status report with Android's own limits. A CDMA status
 * carries an error class in bits 24 and 25. A negative number stands for a report that is
 * missing or cannot be read.
 *
 * See `handleSmsStatusReport` in Android's `SmsDispatchersController`.
 */
fun deliveryOf(status: Int): DeliveryResult =
    when {
        status < 0 -> {
            DeliveryResult.UNKNOWN
        }

        status > LARGEST_GSM_STATUS -> {
            when ((status shr CDMA_CLASS_SHIFT) and CDMA_CLASS_BITS) {
                CDMA_NO_ERROR -> DeliveryResult.DELIVERED
                CDMA_TEMPORARY -> DeliveryResult.PENDING
                else -> DeliveryResult.NOT_DELIVERED
            }
        }

        status < STILL_TRYING -> {
            DeliveryResult.DELIVERED
        }

        status < GIVEN_UP -> {
            DeliveryResult.PENDING
        }

        else -> {
            DeliveryResult.NOT_DELIVERED
        }
    }

/** What a part's delivery becomes when [next] is read. A final answer outlives "still trying". */
fun DeliveryResult.then(next: DeliveryResult): DeliveryResult =
    when {
        this == DeliveryResult.DELIVERED || next == DeliveryResult.UNKNOWN -> this
        this == DeliveryResult.NOT_DELIVERED && next == DeliveryResult.PENDING -> this
        else -> next
    }

enum class ResultKind { SENT, DELIVERY }

private const val ADDRESS = "sablab-send://result/"

/**
 * The data address of one result request. Android treats two requests that differ only in their
 * extras as one, so everything that tells them apart is here, as ids.
 */
data class ResultAddress(
    val send: Long,
    val attempt: Int,
    val part: Int,
    val kind: ResultKind,
) {
    override fun toString() = "$ADDRESS$send/$attempt/$part/${kind.name}"
}

private val PATH = Regex("""(\d{1,18})/(\d{1,9})/(\d{1,9})/(SENT|DELIVERY)""")

fun parseResultAddress(text: String?): ResultAddress? =
    text
        ?.takeIf { it.startsWith(ADDRESS) }
        ?.let { PATH.matchEntire(it.removePrefix(ADDRESS))?.groupValues?.drop(1) }
        ?.let { (send, attempt, part) ->
            ResultAddress(
                send.toLong(),
                attempt.toInt(),
                part.toInt(),
                ResultKind.valueOf(text.substringAfterLast('/')),
            )
        }
