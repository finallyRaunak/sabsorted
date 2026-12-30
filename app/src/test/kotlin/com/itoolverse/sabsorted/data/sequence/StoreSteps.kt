// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A table of steps.
@file:Suppress("LongMethod", "CyclomaticComplexMethod", "ReturnCount", "MaxLineLength")

// The steps of the outside world.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef

internal suspend fun SequenceApp.step(op: Op) {
    phone.now += SECOND * (1 + op.a % 90)
    stepOfTheStore(op)
    stepOfThePerson(op)
    stepOfTheApp(op)
}

internal suspend fun SequenceApp.stepOfTheStore(op: Op) {
    val some = live.values.toList().pick(op.a)
    val pictures = live.values.filter { it.ref.kind == MessageKind.MMS }
    when (op.kind) {
        OpKind.SMS -> {
            newSms(op)
        }

        OpKind.MMS -> {
            newMms(op)
        }

        OpKind.REMOVE -> {
            some?.let { gone(it.ref) }
        }

        OpKind.COME_BACK -> {
            val away = uids.filter { uid -> live.values.none { it.uid === uid } }.pick(op.a) ?: return
            val kind = away.full.ref.kind
            val same = away.full.ref.takeIf { it !in live && op.b % 2 == 0 }
            place(same ?: MessageRef(kind, freeId(kind, op.c)), away.full, away.family)
        }

        OpKind.COPY -> {
            val one = some ?: return
            place(MessageRef(one.ref.kind, freeId(one.ref.kind, op.c)), one.full, one.uid.family)
        }

        OpKind.NEAR_COPY, OpKind.NEW_ID -> {
            val one = some ?: return
            val full = if (op.kind == OpKind.NEW_ID) one.full else nearForm(one.full, op.b)
            val unread = one.unread.toSet()
            gone(one.ref)
            val to = MessageRef(one.ref.kind, freeId(one.ref.kind, op.c))
            place(to, full, one.uid.family, unread)
        }

        OpKind.CONTENT -> {
            changeContent(some ?: return, op)
        }

        OpKind.PARTIES -> {
            changeParties(some ?: return, op)
        }

        OpKind.BOX -> {
            val one = some ?: return
            val next =
                when (one.full.box) {
                    MessageBox.OUTBOX -> listOf(MessageBox.SENT, MessageBox.FAILED).pick(op.b)!!
                    MessageBox.DRAFT -> MessageBox.SENT
                    MessageBox.FAILED -> MessageBox.OUTBOX
                    else -> return
                }
            if (one.full.box == MessageBox.DRAFT) broughtBack(one)
            one.full = one.full.with(box = next)
            rewrite(one)
        }

        OpKind.READ -> {
            val one = some ?: return
            one.full = one.full.with(isRead = !one.full.isRead)
            rewrite(one)
        }

        OpKind.THREAD -> {
            val one = some ?: return
            val thread = one.full.threadId ?: return
            live.values.filter { it.full.threadId == thread }.forEach {
                it.full = it.full.with(threadId = thread + 1_000_000_007L * (1 + op.b % 5))
                rewrite(it)
            }
        }

        OpKind.SENT_AT -> {
            val one = some ?: return
            isSentChanged = true
            one.full = one.full.with(dateSentMs = one.full.dateMs + 3 * DAY_MS)
            rewrite(one)
        }

        OpKind.UNREAD_PART -> {
            val one = pictures.pick(op.a) ?: return
            val part = one.full.parts.pick(op.b) ?: return
            one.unread += part.index
            one.uid.wasUnread = true
            rewrite(one)
        }

        OpKind.PART_BACK -> {
            val one = pictures.filter { it.unread.isNotEmpty() }.pick(op.a) ?: return
            one.unread.clear()
            one.uid.mayBeNoteWhole = true
            // The index was made without it, and only a hidden or noted row is compared whole.
            one.isUnindexed = true
            contentAt.getOrPut(one.ref to one.full.dateMs) { mutableSetOf() } += "without a part"
            rewrite(one)
        }

        OpKind.CLOCK -> {
            phone.now += listOf(MINUTE_MS, DAY_MS, 8 * DAY_MS).pick(op.b)!!
        }

        else -> {
            Unit
        }
    }
}
