// A result request is told apart by its data address alone: Android ignores extras when it compares two.

package com.itoolverse.sabsorted.messaging.send

import android.net.Uri
import androidx.core.net.toUri

private const val PREFIX = "sabsorted-result://"
private const val SENT = "sent"
private const val DELIVERY = "delivery"
private val FORM = Regex("$PREFIX($SENT|$DELIVERY)/(-?[0-9]+)/([0-9]+)/([0-9]+)")

/** Ids only. */
internal fun ResultAddress.toUriString(): String {
    val kind = if (isDelivery) DELIVERY else SENT
    return "$PREFIX$kind/$send/$attempt/$part"
}

fun ResultAddress.toUri(): Uri = toUriString().toUri()

/** Null for anything that [toUriString] would not have written. */
@Suppress("ReturnCount")
internal fun String?.toResultAddress(): ResultAddress? {
    val found = FORM.matchEntire(this ?: return null)?.groupValues ?: return null
    val (send, attempt, part) = found.drop(2)
    val address =
        ResultAddress(
            send.toLongOrNull() ?: return null,
            attempt.toIntOrNull()?.takeIf { it > 0 } ?: return null,
            part.toIntOrNull() ?: return null,
            found[1] == DELIVERY,
        )
    // One spelling for each address: "05" is not ours.
    return address.takeIf { it.toUriString() == this }
}
