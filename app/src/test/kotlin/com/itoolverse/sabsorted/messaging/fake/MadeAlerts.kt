// Made-up alerts, and what the poster would ask to be built.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertMark
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.parser.AlertChannel
import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.FoundCode
import java.time.Instant

const val MADE_NUMBER = "+91 00000 12345"

fun madeKey(id: Long = 1) = AlertKey.Row(MessageRef(MessageKind.SMS, id), 1_000 + id)

fun codes(vararg values: String) =
    CodeResult(
        codes = values.map { FoundCode(it, null, Instant.EPOCH, false) },
        isProtected = values.isNotEmpty(),
        purpose = null,
    )

@Suppress("LongParameterList") // One for each thing an alert is made from.
fun made(
    key: AlertKey = madeKey(),
    sender: String? = MADE_NUMBER,
    body: String? = "See you at six",
    codes: CodeResult? = null,
    channel: AlertChannel = if (codes == null) AlertChannel.PEOPLE else AlertChannel.CODES,
    content: AlertContent = AlertContent.TEXT,
    mark: AlertMark = AlertMark.NONE,
    chatKey: String? = "chat",
    way: AlertWay = AlertWay.SOUND,
    listDateMs: Long = LIST_DATE,
) = NewAlert(key, chatKey, sender, body, codes, channel, way, listDateMs, null, 1, content, mark)

const val LIST_DATE = 1_700_000_000_000L

fun NewAlert.posting(
    sound: Boolean = way == AlertWay.SOUND,
    again: Boolean = false,
    group: String? = chatKey?.let { "g-$it" },
    stamp: Long = 50,
    heard: Long = 40,
) = Posting.Message(this, group, sound, stamp, again, heard)
