// What a fetched file holds, and what of it is written to the store. A file comes from outside: its size, its
// parts and its recipients are limited.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.store.FetchedContent
import com.itoolverse.sabsorted.data.store.FetchedPart
import com.itoolverse.sabsorted.data.store.WaitingNotice
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsPart
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import java.util.Locale

/** Far above what a network carries. */
private const val MAX_FILE_BYTES = 8L * 1024 * 1024
private const val MAX_RECIPIENTS = 100

/** A longer text is written as a file, as a row that large could not be read back. */
private const val MAX_TEXT_BYTES = 512 * 1024

/** "Permanent failure, message not found". */
private const val STATUS_NOT_FOUND = 0xE2

private val TEXT_TYPES = setOf("text/plain", "text/html", "application/smil")

internal sealed interface FetchedFile {
    /** A message that can be written. */
    class Whole(
        val read: MmsRead.Retrieved,
    ) : FetchedFile

    /** It decodes, but it is a single part that no report of success came for, so it may have been cut. */
    class Cut(
        val read: MmsRead.Retrieved,
    ) : FetchedFile

    /** The server says it no longer has the message. */
    data object Gone : FetchedFile

    /** The server says it does not give it now. */
    data object Refused : FetchedFile

    data object Unreadable : FetchedFile

    data object TooLarge : FetchedFile

    data object Missing : FetchedFile
}

/** [isReported]: Android said this very file was fetched. */
internal fun MmsFiles.fetched(
    name: String,
    isReported: Boolean,
): FetchedFile {
    val size = size(name)
    return when {
        size <= 0 -> FetchedFile.Missing
        size > MAX_FILE_BYTES -> FetchedFile.TooLarge
        else -> read(name)?.let { judged(readMms(it), isReported) } ?: FetchedFile.Missing
    }
}

private fun judged(
    read: MmsRead,
    isReported: Boolean,
): FetchedFile =
    when (read) {
        is MmsRead.Retrieved -> {
            if (read.to.size + read.cc.size > MAX_RECIPIENTS) {
                FetchedFile.TooLarge
            } else if (read.showsItsLength || isReported) {
                FetchedFile.Whole(read)
            } else {
                FetchedFile.Cut(read)
            }
        }

        is MmsRead.NotRetrieved -> {
            if (read.status == STATUS_NOT_FOUND) FetchedFile.Gone else FetchedFile.Refused
        }

        else -> {
            FetchedFile.Unreadable
        }
    }

/** [notice] is null once it has gone; the time and SIM are then taken from what else is known. */
internal fun contentOf(
    read: MmsRead.Retrieved,
    notice: WaitingNotice?,
    subId: Int?,
    nowSeconds: Long,
    own: OwnNumbers,
): FetchedContent {
    val sender = read.sender ?: notice?.sender
    val others = read.to + read.cc
    // With one recipient that is this phone. With more, all but this phone are in the chat.
    val chat = if (others.size > 1) listOfNotNull(sender) + others else listOfNotNull(sender)
    return FetchedContent(
        sender = sender,
        to = read.to,
        cc = read.cc,
        subject = read.subject,
        dateSeconds = notice?.dateSeconds ?: read.dateSeconds ?: nowSeconds,
        sentAtSeconds = read.dateSeconds,
        subId = subId,
        parts = read.parts.map(::fetchedPart),
        chat = chat.filterNot { it != sender && own.isOwn(it) }.toSet(),
    )
}

private fun fetchedPart(part: MmsPart): FetchedPart {
    val type = part.contentType.lowercase(Locale.ROOT)
    val isText = type in TEXT_TYPES && part.data.size <= MAX_TEXT_BYTES
    return FetchedPart(
        contentType = type,
        data = part.data,
        text = if (isText) part.text else null,
        name = part.name,
        contentId = part.contentId,
        contentLocation = part.contentLocation,
    )
}
