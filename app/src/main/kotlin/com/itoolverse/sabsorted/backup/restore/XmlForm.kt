// A message of the phone as it would come back from an XML export of it: pairing compares that too, or our own
// export would double it. The message itself is never changed.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart

/** [keeps] gives a text as the XML file can hold it. */
internal fun asFromXml(
    message: StoredMessage,
    keeps: (String) -> String,
): StoredMessage =
    StoredMessage(
        ref = message.ref,
        box = message.box,
        // An empty address and an empty subject come back as none.
        parties = message.parties.filter { it.address.isNotEmpty() }.map { Party(it.role, keeps(it.address)) },
        body = keeps(message.body),
        dateMs = message.dateMs,
        dateSentMs = message.dateSentMs,
        isRead = message.isRead,
        subId = message.subId,
        threadId = message.threadId,
        subject = message.subject?.takeIf { it.isNotEmpty() }?.let(keeps),
        parts =
            message.parts.map { part ->
                val text = part.text?.let(keeps) ?: return@map part
                StoredPart(part.index, keeps(part.contentType), text, text.toByteArray().size.toLong(), null)
            },
        notice = message.notice,
    )
