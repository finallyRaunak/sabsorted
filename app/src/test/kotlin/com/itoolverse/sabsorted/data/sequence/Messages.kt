// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// One branch for each shape of a message.
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "MaxLineLength")

// Made-up messages, and the ways another app changes one.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.parser.fixtures.phoneSender

internal fun <T> List<T>.pick(number: Int): T? = if (isEmpty()) null else this[number % size]

internal fun SequenceApp.words(
    choice: Int,
    number: Int,
) = when (choice % 6) {
    0 -> "482915 is your made-up OTP for login qx${number}x. Do not share it with anyone."
    1 -> "Zebra made-up offer qx${number}x."
    else -> "Made-up note qx${number}x."
}

internal fun SequenceApp.dateFor(
    choice: Int,
    kind: MessageKind,
): Long {
    val other =
        live.values
            .toList()
            .pick(choice / 16)
            ?.full
            ?.dateMs
    val date =
        when (choice % 16) {
            0 -> phone.now - 20 * DAY_MS
            1 -> phone.now - 8 * DAY_MS
            2 -> phone.now + 2 * DAY_MS
            3, 4, 5 -> other ?: phone.now
            6 -> phone.now / SECOND * SECOND
            else -> phone.now + choice % 977
        }
    return if (kind == MessageKind.MMS) date / SECOND * SECOND else date
}

internal fun SequenceApp.thread(parties: List<Party>) =
    parties
        .filter { it.address != phoneSender(OWN_NUMBER) }
        .map { it.address.takeLast(3).toLongOrNull() ?: 0 }
        .sorted()
        .fold(1L) { all, one -> all * 1_000 + one }

internal fun SequenceApp.newSms(op: Op): Live {
    val number = ++contents
    val sender = phoneSender(1 + op.a % 3)
    val box =
        when (op.b % 14) {
            0 -> MessageBox.DRAFT
            1 -> MessageBox.SENT
            2 -> MessageBox.OUTBOX
            else -> MessageBox.INBOX
        }
    val date = dateFor(op.c, MessageKind.SMS)
    val parties = listOf(Party(if (box.isIncoming) PartyRole.FROM else PartyRole.TO, sender))
    val sent =
        when (op.b / 14 % 9) {
            0 -> date + 2 * DAY_MS
            1 -> date + DAY_MS / 2
            2 -> date - MINUTE_MS
            else -> null
        }
    val message =
        StoredMessage(
            MessageRef(MessageKind.SMS, 0),
            box,
            parties,
            words(op.a / 3, number),
            date,
            sent,
            false,
            null,
            thread(parties).takeIf { op.c % 9 != 0 },
        )
    return place(MessageRef(MessageKind.SMS, freeId(MessageKind.SMS, op.c / 9)), message, number)
}

internal fun SequenceApp.newMms(op: Op): Live {
    val number = ++contents
    val box = if (op.b % 9 == 0) MessageBox.SENT else MessageBox.INBOX
    val sender = 1 + op.a % 3
    val others = listOf(emptyList(), emptyList(), listOf(4), listOf(4, 5))[op.a / 3 % 4]
    val from = if (box.isIncoming) phoneSender(sender) else "insert-address-token"
    val to = (if (box.isIncoming) listOf(OWN_NUMBER) else listOf(sender)) + others
    val parties =
        listOf(Party(PartyRole.FROM, from)) + to.map { Party(PartyRole.TO, phoneSender(it)) }
    val date = dateFor(op.c, MessageKind.MMS)
    val shape = op.b / 9 % 6
    val text = StoredPart(0, "text/plain", words(op.a / 12, number), 20, null)
    val file = StoredPart(1, "image/jpeg", null, 100, "hash-${op.c % 3}")
    val message =
        StoredMessage(
            MessageRef(MessageKind.MMS, 0),
            box,
            parties,
            "",
            date,
            if (op.b / 54 % 9 == 0) date + 2 * DAY_MS else null,
            false,
            null,
            thread(parties).takeIf { op.c % 9 != 0 },
            subject = if (shape == 0 || shape == 3) words(op.a / 12, number) else null,
            // Shape 3 has its words in the subject alone, shape 4 no picture, shape 5 a picture alone.
            parts =
                when (shape) {
                    3, 5 -> listOf(file)
                    4 -> listOf(text)
                    else -> listOf(text, file)
                },
        )
    val unread = if (op.b % 7 == 0) setOf(message.parts.last().index) else emptySet()
    return place(MessageRef(MessageKind.MMS, freeId(MessageKind.MMS, op.c / 9)), message, number, unread)
}

internal fun SequenceApp.nearForm(
    full: StoredMessage,
    choice: Int,
): StoredMessage =
    if (full.ref.kind == MessageKind.MMS) {
        full.with(subject = null)
    } else if (choice % 2 == 0) {
        full.with(dateMs = full.dateMs / SECOND * SECOND)
    } else {
        full.with(parties = full.parties.map { Party(it.role, it.address.removePrefix("+91")) })
    }

internal fun SequenceApp.changeContent(
    one: Live,
    op: Op,
) {
    val number = ++contents
    val words = words(op.b, number)
    val old = one.full
    var family = number
    val full =
        if (old.ref.kind == MessageKind.SMS) {
            old.with(body = words, dateMs = if (op.c % 3 == 0) old.dateMs + 5 else old.dateMs)
        } else {
            when (op.c % 4) {
                0 -> {
                    old.with(subject = words)
                }

                1 -> {
                    family = one.uid.family
                    old.with(
                        parts =
                            old.parts.map {
                                if (it.sha256 ==
                                    null
                                ) {
                                    it
                                } else {
                                    StoredPart(it.index, it.contentType, null, 100, "other-$number")
                                }
                            },
                    )
                }

                else -> {
                    old.with(
                        parts =
                            old.parts.map {
                                if (it.text == null) it else StoredPart(it.index, it.contentType, words, 20, null)
                            },
                    )
                }
            }
        }
    val unread =
        if (op.b % 5 == 0) {
            full.parts
                .map { it.index }
                .takeLast(1)
                .toSet()
        } else {
            emptySet()
        }
    // As the same message: the words of the old one still stand in it.
    if (identOf(full) == one.uid.ident) return
    if ("qx${one.uid.family}x" in textOf(full)) family = one.uid.family
    val isPlain = full.dateMs == old.dateMs
    val was = one.isUnindexed
    val now = place(one.ref, full, family, unread)
    // Documented: the text alone of an ordinary message is not looked at.
    now.isUnindexed = now.isUnindexed || isPlain || was
}

internal fun SequenceApp.changeParties(
    one: Live,
    op: Op,
) {
    val old = one.full
    val parties =
        if (old.ref.kind == MessageKind.SMS) {
            old.parties.map { Party(it.role, phoneSender(1 + op.b % 3)) }
        } else if (op.b % 2 == 0) {
            val more = Party(PartyRole.TO, phoneSender(6))
            if (old.parties.any { it.address == more.address }) {
                old.parties.filter { it.address != more.address }
            } else {
                old.parties + more
            }
        } else {
            old.parties.map {
                if (it.role == PartyRole.FROM && old.box.isIncoming) Party(it.role, phoneSender(1 + op.c % 3)) else it
            }
        }
    val full = old.with(parties = parties, threadId = if (op.c % 2 == 0) old.threadId else thread(parties))
    if (identOf(full) == one.uid.ident) return
    val isOld = old.ref.kind == MessageKind.MMS && old.dateMs <= phone.now - 6 * DAY_MS
    val unread = one.unread.toSet()
    val was = one.isUnindexed
    val now = place(one.ref, full, one.uid.family, unread)
    now.isUnindexed = now.isUnindexed || was || isOld
    now.isOldMoved = isOld
}
