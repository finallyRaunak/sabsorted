// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Whether a row can be taken for its message without reading it. The lists and the acts on a chat ask the same.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageStub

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
 * Whether a row may say which chat [stub] is of, with nothing else read: it is of the message, its thread is
 * known, and it is an SMS, as who a picture message is from or to is not among the light columns.
 */
@Suppress("LongParameterList") // One for each column compared.
internal fun saysChat(
    stub: MessageStub,
    rowDateMs: Long,
    rowBox: MessageBox,
    rowThreadId: Long?,
    rowPartyMark: Long?,
) = stub.ref.kind == MessageKind.SMS &&
    rowThreadId != null &&
    stub.threadId != null &&
    isOfSame(stub.dateMs, stub.box, stub.threadId, stub.partyMark, rowDateMs, rowBox, rowThreadId, rowPartyMark)
