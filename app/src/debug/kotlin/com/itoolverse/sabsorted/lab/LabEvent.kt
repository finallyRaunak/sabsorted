// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

enum class LabArea { RECEIVE, SEND, MMS, BACKUP, STORAGE, SPEED, NAV, ROLE, PROBE, DATA }

/** What happened. An experiment may add its own, at the end. */
enum class LabStep {
    RECEIVED,
    SAVED,
    SAVE_REFUSED,
    HELD,
    RESERVED,
    LAST_COPY,
    ALERTED,
    SEEN_SET,
    KILLED,
    RECOVERED,
    PROCESS_START,
    SECOND_BROADCAST,
    HANDED_OVER,
    SENT_RESULT,
    DELIVERY_RESULT,
    DRAFT_SAVED,
    UNDO_FIRED,
    NOTICE,
    FETCH_ASKED,
    FETCH_RESULT,
    WRITTEN,
    VERIFIED,
    FOUND,
    OPENED,
    COMMITTED,
    RESULT,
    ERROR,
    SAVED_LATE,

    /** An alert was not listed within its first wait; the value is how many alerts gave way for it. */
    LISTED_LATE,

    /** One alert that gave way for a late one; the value is the late one's message. */
    GAVE_WAY,
}

/**
 * One line of the event log, a field for each of its columns. It holds numbers and states only,
 * never anything of a message.
 */
@Suppress("LongParameterList")
class LabRecord(
    val elapsedNanos: Long,
    val wallMillis: Long,
    val pid: Int,
    val area: LabArea,
    val step: LabStep,
    val id: Long,
    val value: Long,
)
