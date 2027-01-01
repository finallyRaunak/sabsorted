// Text from outside, made safe to show: a sender and a body are a stranger's.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.parser.AlertChannel

/** Android keeps no more of a notification's text, and Binder refuses a notification of about 1 MB. */
internal const val BODY_CHARS = 1_024
internal const val NAME_CHARS = 100
internal const val CODE_CHARS = 24

private const val JOINER_NOT = 0x200C
private const val JOINER = 0x200D
private const val FEWEST_DIGITS = 3
private const val NUMBER_MARKS = " -.()"

/**
 * Without the invisible characters that can turn a code or a name around, and without control characters, and
 * no longer than [max]. The two joiners stay, as Indian scripts are written with them. Null when nothing is left.
 */
internal fun shown(
    text: String?,
    max: Int,
    keepLines: Boolean = false,
): String? {
    if (text == null) return null
    val out = StringBuilder()
    var at = 0
    // One more than fits, to know that something was cut.
    while (at < text.length && out.length <= max) {
        val point = text.codePointAt(at)
        at += Character.charCount(point)
        when {
            point == '\n'.code && keepLines -> out.append('\n')
            Character.isISOControl(point) -> out.append(' ')
            point == JOINER || point == JOINER_NOT -> out.appendCodePoint(point)
            Character.getType(point) != Character.FORMAT.toInt() -> out.appendCodePoint(point)
        }
    }
    if (out.length > max) {
        var end = max - 1
        if (Character.isHighSurrogate(out[end - 1])) end--
        out.setLength(end)
        out.append('…')
    }
    return out.toString().trim().takeIf { it.isNotEmpty() }
}

/** Whether an answer can reach [sender]: it is a number, not a sender name. */
internal fun canBeAnswered(sender: String?): Boolean {
    val name = shown(sender, NAME_CHARS)?.removePrefix("+") ?: return false
    return name.all { it.isDigit() || it in NUMBER_MARKS } && name.count { it.isDigit() } >= FEWEST_DIGITS
}

/** A code, or a clear word of one: never marked, and always on the codes channel. */
internal val NewAlert.isOfCode: Boolean
    get() = channel == AlertChannel.CODES || codes?.codes?.isNotEmpty() == true

/** Whether its own alert would be heard, on a channel as the app makes it. What the person did to one is not asked. */
internal val NewAlert.isHeardByItself: Boolean
    get() = way == AlertWay.SOUND && (isOfCode || !channel.isQuiet)

/** [isHeardByItself] of the message this posts, which may have been told to keep quiet. */
internal val Posting.isHeardByItself: Boolean
    get() = sound && (this as? Posting.Message)?.alert?.isHeardByItself != false
