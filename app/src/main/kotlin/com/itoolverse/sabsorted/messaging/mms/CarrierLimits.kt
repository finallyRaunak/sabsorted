// What the network of a SIM says of picture messages.

package com.itoolverse.sabsorted.messaging.mms

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.telephony.SmsManager

/*
 * What is taken where the network's settings cannot be read, or do not say: the defaults of Android's
 * CarrierConfigManager, which Android's own MMS service goes by.
 */
private const val DEFAULT_MAX_BYTES = 300 * 1024

/** [maxBytes] is of the whole encoded message. */
data class PictureLimits(
    val maxBytes: Int = DEFAULT_MAX_BYTES,
    val isEnabled: Boolean = true,
    val isGroupAllowed: Boolean = true,
    val maxRecipients: Int = Int.MAX_VALUE,
) {
    /** With the person's own limit, which can only be lower than the network's. */
    fun withLimit(limitKb: Int?): Int =
        if (limitKb == null || limitKb <= 0) maxBytes else minOf(maxBytes.toLong(), limitKb * BYTES_IN_KB).toInt()

    private companion object {
        const val BYTES_IN_KB = 1024L
    }
}

fun interface CarrierLimits {
    /** Never throws; the defaults where nothing can be read. */
    fun of(subId: Int): PictureLimits
}

/** [CarrierLimits] from the settings SmsManager gives for a SIM. */
class AndroidCarrierLimits(
    context: Context,
) : CarrierLimits {
    private val context = context.applicationContext

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Android throws on a phone without telephony.
    override fun of(subId: Int): PictureLimits =
        try {
            limitsOf(manager(subId).carrierConfigValues)
        } catch (e: Exception) {
            PictureLimits()
        }

    private fun limitsOf(values: Bundle): PictureLimits {
        val defaults = PictureLimits()
        return PictureLimits(
            maxBytes =
                values.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE).takeIf { it > 0 } ?: defaults.maxBytes,
            isEnabled = values.getBoolean(SmsManager.MMS_CONFIG_MMS_ENABLED, defaults.isEnabled),
            isGroupAllowed = values.getBoolean(SmsManager.MMS_CONFIG_GROUP_MMS_ENABLED, defaults.isGroupAllowed),
            maxRecipients =
                values.getInt(SmsManager.MMS_CONFIG_RECIPIENT_LIMIT).takeIf { it > 0 } ?: defaults.maxRecipients,
        )
    }

    private fun manager(subId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java).createForSubscriptionId(subId)
        } else {
            @Suppress("DEPRECATION") // Its replacement came with API 31.
            SmsManager.getSmsManagerForSubscriptionId(subId)
        }
}
