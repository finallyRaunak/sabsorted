// A message of the phone as it would come back from an XML export of it: pairing compares that too, or our own
// export would double it. The message itself is never changed.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.xml.inXmlOrder
import com.itoolverse.sabsorted.backup.xml.xmlNumberOf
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
        // As the export numbers them and the import orders them, which leaves the phone's own order.
        parts =
            inXmlOrder(message.parts.map { asFromXml(it, keeps) }) { xmlNumberOf(it.contentType, it.index) }
                .mapIndexed { place, part -> part.at(place) },
        notice = message.notice,
    )

private fun asFromXml(
    part: StoredPart,
    keeps: (String) -> String,
): StoredPart {
    val text = part.text?.let(keeps) ?: return part
    return StoredPart(part.index, keeps(part.contentType), text, text.toByteArray().size.toLong(), null)
}

private fun StoredPart.at(place: Int) = StoredPart(place, contentType, text, byteLength, sha256, rowId)
