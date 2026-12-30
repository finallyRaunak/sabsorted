// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Whether a row can be taken for its message without reading it. The lists and the acts on a chat ask the same.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageStub

/** A picture message dated this long ago or less, or ahead of now, is asked for its parties each time. */
private const val NEW_PARTIES_MS = 7 * 86_400_000L

/**
 * Whether who a picture message is from or to is to be asked of the store although its row agrees with the light
 * columns. Android writes the addresses after the message, at once. An older one is taken at its row's word
 * unless it was read or unread since, and each is checked once in the background at a start of the app.
 */
internal fun isAskedAfresh(
    dateMs: Long,
    isRead: Boolean,
    rowIsRead: Boolean,
    nowMs: Long,
) = dateMs > nowMs - NEW_PARTIES_MS || isRead != rowIsRead

/** What a row and a message must share: date and box, thread where both are known, parties where told. */
@Suppress("LongParameterList") // One for each column compared.
internal fun isOfSame(
    dateMs: Long,
    box: MessageBox,
    threadId: Long?,
    partyMark: Long?,
    rowDateMs: Long,
    rowBox: MessageBox,
    rowThreadId: Long?,
    rowPartyMark: Long?,
) = rowDateMs == dateMs &&
    rowBox == box &&
    (rowThreadId == null || threadId == null || rowThreadId == threadId) &&
    (rowPartyMark == null || partyMark == null || rowPartyMark == partyMark)

/**
 * Whether a row may say which chat [stub] is of, with nothing else read: it is of the message and its thread is
 * known. Who a picture message is from or to is not among the light columns, so of one that may still be
 * changing the row does not say it.
 */
@Suppress("LongParameterList") // One for each column compared.
internal fun saysChat(
    stub: MessageStub,
    rowDateMs: Long,
    rowBox: MessageBox,
    rowThreadId: Long?,
    rowPartyMark: Long?,
    rowIsRead: Boolean,
    nowMs: Long,
) = rowThreadId != null &&
    stub.threadId != null &&
    isOfSame(stub.dateMs, stub.box, stub.threadId, stub.partyMark, rowDateMs, rowBox, rowThreadId, rowPartyMark) &&
    (stub.ref.kind == MessageKind.SMS || !isAskedAfresh(stub.dateMs, stub.isRead, rowIsRead, nowMs))
