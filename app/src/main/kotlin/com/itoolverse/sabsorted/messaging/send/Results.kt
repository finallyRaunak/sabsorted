// What Android reports about the parts of a message, and the state that follows. Pure, so that the order in which
// reports arrive can change nothing.

package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.DeliveryResult
import com.itoolverse.sabsorted.data.user.SendState

/** Activity.RESULT_OK. */
internal const val RESULT_ACCEPTED = -1

// The status in a report, as Android reads it.
private const val GSM_PENDING = 32
private const val GSM_FAILED = 64
private const val GSM_HIGHEST = 0xFF
private const val CDMA_CLASS_SHIFT = 24
private const val CDMA_CLASS_MASK = 0x03
private const val CDMA_NO_ERROR = 0
private const val CDMA_TEMPORARY = 2

/**
 * Our own, outside Android's codes: the SIM was not in the phone, so this part was never handed over.
 */
internal const val RESULT_SIM_GONE = -1000

/** Our own too: flight mode was on and Wi-Fi off, so a picture message was not handed over. */
internal const val RESULT_CUT_OFF = -1001

/*
 * The results of a picture message, stored apart from those of an SMS, where the same number means another thing:
 * one of these less Android's code. After an unclear one the message may have gone.
 */
internal const val PICTURE_FAILED = -2000
internal const val PICTURE_UNCLEAR = -3000
private const val PICTURE_CODES = 1000

/** The code of a picture message's server that did not take it, in place of Android's. */
internal const val PICTURE_SERVER = 100

/** What is known of one part of one attempt. No [sentResult]: not answered. */
data class PartResult(
    val sentResult: Int? = null,
    val sentError: Int? = null,
    val delivery: DeliveryResult? = null,
) {
    val isAccepted get() = sentResult == RESULT_ACCEPTED

    /** Answered, and it may have gone all the same. */
    val isUnclear get() = sentResult != null && sentResult in PICTURE_UNCLEAR - PICTURE_CODES + 1..PICTURE_UNCLEAR
}

/**
 * A part once accepted stays accepted; of two failures the first is kept, Android's before our own, and an
 * unclear one before a definite one.
 */
internal fun PartResult.withSent(
    code: Int,
    error: Int?,
): PartResult {
    val hasNothingOfAndroid = sentResult == null || sentResult == RESULT_SIM_GONE
    val other = copy(sentResult = code, sentError = error)
    val isStronger = code == RESULT_ACCEPTED || (other.isUnclear && !isUnclear)
    return if (hasNothingOfAndroid || (!isAccepted && isStronger)) other else this
}

/** A report of success stays, and a final result is not replaced by "still trying". */
internal fun PartResult.withDelivery(result: DeliveryResult?): PartResult {
    val isNews =
        when (delivery) {
            null, DeliveryResult.STILL_TRYING -> result != null
            DeliveryResult.NOT_DELIVERED -> result == DeliveryResult.DELIVERED
            DeliveryResult.DELIVERED -> false
        }
    return if (isNews) copy(delivery = result) else this
}

/**
 * [status] as the report holds it, negative when it could not be read. A CDMA report has its error class in the
 * upper bits, beyond any GSM status.
 */
internal fun deliveryOf(status: Int): DeliveryResult? =
    when {
        status < 0 -> null
        status > GSM_HIGHEST -> cdmaDeliveryOf((status shr CDMA_CLASS_SHIFT) and CDMA_CLASS_MASK)
        status < GSM_PENDING -> DeliveryResult.DELIVERED
        status < GSM_FAILED -> DeliveryResult.STILL_TRYING
        else -> DeliveryResult.NOT_DELIVERED
    }

private fun cdmaDeliveryOf(errorClass: Int) =
    when (errorClass) {
        CDMA_NO_ERROR -> DeliveryResult.DELIVERED
        CDMA_TEMPORARY -> DeliveryResult.STILL_TRYING
        else -> DeliveryResult.NOT_DELIVERED
    }

private fun List<PartResult>.isSent() = isNotEmpty() && all { it.isAccepted }

private fun List<PartResult>.isDelivered() = isNotEmpty() && all { it.delivery == DeliveryResult.DELIVERED }

/**
 * The state of a message that was handed over, from the parts of all its [attempts], oldest first. Until
 * [isWaitOver] a latest attempt with a part unanswered leaves it SENDING, unless an attempt is sent already.
 */
fun stateOf(
    attempts: List<List<PartResult>>,
    isWaitOver: Boolean = false,
): SendState {
    val isSent = attempts.any { it.isSent() }
    val isWaiting = !isSent && !isWaitOver && attempts.lastOrNull()?.any { it.sentResult == null } != false
    val parts = attempts.flatten()
    return when {
        isWaiting -> SendState.SENDING
        attempts.any { it.isDelivered() } -> SendState.DELIVERED
        isSent -> SendState.SENT
        parts.isNotEmpty() && parts.none { it.sentResult == null || it.isAccepted || it.isUnclear } -> SendState.FAILED
        else -> SendState.UNKNOWN
    }
}

/** The changes that results and the end of the wait may make. None of them leads to SENDING. */
internal fun SendState.mayBecome(to: SendState): Boolean =
    to in
        when (this) {
            SendState.SENDING -> {
                listOf(SendState.SENT, SendState.DELIVERED, SendState.FAILED, SendState.UNKNOWN)
            }

            SendState.SENT -> {
                listOf(SendState.DELIVERED)
            }

            SendState.UNKNOWN -> {
                listOf(SendState.SENT, SendState.FAILED, SendState.DELIVERED)
            }

            SendState.FAILED -> {
                listOf(SendState.SENT, SendState.DELIVERED, SendState.UNKNOWN)
            }

            SendState.DRAFT, SendState.UNDO_WAIT, SendState.DELIVERED -> {
                emptyList()
            }
        }

enum class SendReason { NO_SIGNAL, FLIGHT_MODE, SIM_GONE, REFUSED, UNKNOWN, DATA_OFF, NOT_SET_UP }

/** [code] is the result code, Android's or [RESULT_SIM_GONE], kept for a reason it does not tell. */
data class SendProblem(
    val reason: SendReason,
    val code: Int,
)

// The result codes of SmsManager, named here: the RIL ones came with API 30.
private const val ERROR_RADIO_OFF = 2
private const val ERROR_NO_SERVICE = 4
private const val ERROR_SHORT_CODE_NOT_ALLOWED = 7
private const val ERROR_SHORT_CODE_NEVER_ALLOWED = 8
private const val UNEXPECTED_EVENT_STOP_SENDING = 28
private const val RIL_NETWORK_NOT_READY = 116
private const val RIL_SIM_ABSENT = 120
private const val RIL_NO_SUBSCRIPTION = 134
private const val RIL_NO_NETWORK_FOUND = 135

// Those of SmsManager for a picture message.
private const val MMS_UNABLE_CONNECT = 3
private const val MMS_CONFIGURATION = 7
private const val MMS_NO_DATA_NETWORK = 8
private const val MMS_INVALID_SUBSCRIPTION = 9
private const val MMS_INACTIVE_SUBSCRIPTION = 10
private const val MMS_DATA_DISABLED = 11
private const val MMS_DISABLED_BY_CARRIER = 12

private val REASONS =
    mapOf(
        RESULT_SIM_GONE to SendReason.SIM_GONE,
        RESULT_CUT_OFF to SendReason.FLIGHT_MODE,
        ERROR_RADIO_OFF to SendReason.FLIGHT_MODE,
        ERROR_NO_SERVICE to SendReason.NO_SIGNAL,
        RIL_NETWORK_NOT_READY to SendReason.NO_SIGNAL,
        RIL_NO_NETWORK_FOUND to SendReason.NO_SIGNAL,
        RIL_SIM_ABSENT to SendReason.SIM_GONE,
        RIL_NO_SUBSCRIPTION to SendReason.SIM_GONE,
        ERROR_SHORT_CODE_NOT_ALLOWED to SendReason.REFUSED,
        ERROR_SHORT_CODE_NEVER_ALLOWED to SendReason.REFUSED,
        UNEXPECTED_EVENT_STOP_SENDING to SendReason.REFUSED,
        PICTURE_UNCLEAR - MMS_UNABLE_CONNECT to SendReason.NO_SIGNAL,
        PICTURE_FAILED - MMS_CONFIGURATION to SendReason.NOT_SET_UP,
        PICTURE_FAILED - MMS_DISABLED_BY_CARRIER to SendReason.NOT_SET_UP,
        PICTURE_FAILED - MMS_NO_DATA_NETWORK to SendReason.DATA_OFF,
        PICTURE_FAILED - MMS_DATA_DISABLED to SendReason.DATA_OFF,
        PICTURE_FAILED - MMS_INVALID_SUBSCRIPTION to SendReason.SIM_GONE,
        PICTURE_FAILED - MMS_INACTIVE_SUBSCRIPTION to SendReason.SIM_GONE,
        PICTURE_FAILED - PICTURE_SERVER to SendReason.REFUSED,
    )

/** Why the latest attempt with a failed part failed. Null when no part did. */
fun problemOf(attempts: List<List<PartResult>>): SendProblem? {
    val code =
        attempts
            .asReversed()
            .firstNotNullOfOrNull { parts -> parts.firstOrNull { it.sentResult != null && !it.isAccepted } }
            ?.sentResult
    return code?.let { SendProblem(REASONS[it] ?: SendReason.UNKNOWN, it) }
}

/** For a message shown as sent: the network reported that it could not deliver it. */
fun isNotDelivered(attempts: List<List<PartResult>>): Boolean =
    stateOf(attempts, isWaitOver = true) == SendState.SENT &&
        attempts.any { parts -> parts.isSent() && parts.any { it.delivery == DeliveryResult.NOT_DELIVERED } }
