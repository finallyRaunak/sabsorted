// The alert of a received message, or its numbered pieces when the alert is the last copy.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertMark
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.parser.AlertChannel
import com.itoolverse.sabsorted.parser.CodeResult
import java.text.BreakIterator

/** Android cuts alert text at 1,024 characters. This leaves room for a number beside each piece. */
internal const val PIECE_CHARS = 1_000

/** What was found out about a message before its alert. */
internal class Judged(
    val way: AlertWay = AlertWay.SOUND,
    val channel: AlertChannel = AlertChannel.OTHER,
    val codes: CodeResult? = null,
    val chatKey: String? = null,
    val mark: AlertMark = AlertMark.NONE,
) {
    /** Without a sound; what is held back stays held back. */
    fun quietened() = if (way == AlertWay.SOUND) with(AlertWay.SILENT) else this

    fun with(
        way: AlertWay = this.way,
        mark: AlertMark = this.mark,
        channel: AlertChannel = this.channel,
    ) = Judged(way, channel, codes, chatKey, mark)
}

/** [copyId] tells apart the last copies of different messages. */
internal fun alertsOf(
    message: SavedMessage,
    judged: Judged,
    receivedElapsedMs: Long?,
    copyId: String,
): List<NewAlert> {
    fun alert(
        key: AlertKey,
        body: String?,
        way: AlertWay,
    ) = NewAlert(
        key = key,
        chatKey = judged.chatKey,
        sender = message.sender,
        body = body,
        codes = judged.codes,
        channel = judged.channel,
        way = way,
        listDateMs = listDateOf(message.arrivedAtMs, message.sentAtMs),
        receivedElapsedMs = receivedElapsedMs,
        subId = message.subId,
        content = message.content,
        mark = judged.mark,
    )

    return when (val kept = message.kept) {
        is Kept.Row -> {
            listOf(alert(AlertKey.Row(kept.ref, message.arrivedAtMs), message.body, judged.way))
        }

        is Kept.InFile -> {
            listOf(alert(AlertKey.Held(kept.id), message.body, judged.way))
        }

        Kept.Nowhere -> {
            // The only copy is shown even where an alert would be held back, then without a sound.
            val way = if (judged.way == AlertWay.HOLD_BACK) AlertWay.SILENT else judged.way
            val pieces = message.body?.let(::piecesOf) ?: listOf(null)
            pieces.mapIndexed { index, piece -> alert(AlertKey.LastCopy(copyId, index + 1), piece, way) }
        }
    }
}

/**
 * In pieces of at most [PIECE_CHARS], cut between characters as a person sees them, so that a vowel sign or a
 * joined emoji stays whole. One longer than a piece is cut, though never inside a pair.
 */
internal fun piecesOf(text: String): List<String> {
    val characters = BreakIterator.getCharacterInstance().apply { setText(text) }
    val pieces = mutableListOf<String>()
    var start = 0
    do {
        var end = minOf(start + PIECE_CHARS, text.length)
        if (end < text.length) {
            val boundary = if (characters.isBoundary(end)) end else characters.preceding(end)
            end =
                when {
                    boundary > start -> boundary
                    text[end - 1].isHighSurrogate() && text[end].isLowSurrogate() -> end - 1
                    else -> end
                }
        }
        pieces += text.substring(start, end)
        start = end
    } while (start < text.length)
    return pieces
}
