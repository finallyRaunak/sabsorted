// A result request is told apart by its data address alone: Android ignores extras when it compares two.

package com.itoolverse.sabsorted.messaging.mms

private const val PREFIX = "sabsorted-picture://"
private const val FETCH = "fetch"
private const val ANSWER = "answer"
private val FORM = Regex("$PREFIX($FETCH|$ANSWER)/([0-9]+)/([0-9]+)")

/** Ids only. [isAnswer] for what was sent to the server, else for a fetch. */
data class MmsAddress(
    val operationId: Long,
    val attempt: Int,
    val isAnswer: Boolean = false,
) {
    fun toUriString() = "$PREFIX${if (isAnswer) ANSWER else FETCH}/$operationId/$attempt"
}

/** Null for anything that [MmsAddress.toUriString] would not have written. */
@Suppress("ReturnCount", "MagicNumber") // One return for each way of not being ours; the groups of the form.
fun String?.toMmsAddress(): MmsAddress? {
    val found = FORM.matchEntire(this ?: return null)?.groupValues ?: return null
    val address =
        MmsAddress(
            found[2].toLongOrNull() ?: return null,
            found[3].toIntOrNull() ?: return null,
            found[1] == ANSWER,
        )
    return address.takeIf { it.toUriString() == this }
}
