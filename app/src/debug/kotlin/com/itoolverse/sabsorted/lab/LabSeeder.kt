// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import com.itoolverse.sabsorted.parser.fixtures.MadeUpSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet

private const val MILLIS_BETWEEN = 60_000L

/** [count] messages of the practice set, newest first, a minute apart before [nowMillis]. */
internal fun seedMessages(
    count: Int,
    nowMillis: Long,
): List<MadeUpSms> =
    List(count) {
        val source = PracticeSet.all[it % PracticeSet.all.size].sms
        MadeUpSms(source.sender, source.body, nowMillis - (it + 1) * MILLIS_BETWEEN, source.simSlot)
    }

/** RESULT with the rows [added]; if short, then ERROR with the number missing (id: the number [asked]). */
internal fun logSeeded(
    log: LabLog,
    asked: Int,
    added: Int,
) {
    log.add(LabArea.PROBE, LabStep.RESULT, value = added.toLong())
    if (added < asked) log.add(LabArea.PROBE, LabStep.ERROR, id = asked.toLong(), value = (asked - added).toLong())
}

/** Fills Android's message store of an emulator with made-up messages. */
class LabSeeder(
    context: Context,
) {
    private val context = context.applicationContext

    /** Adds [count] messages to the inbox, read and seen. Logs and returns the number of rows written. */
    fun add(count: Int): Int {
        val added = insert(count)
        logSeeded(labLog(context), count, added)
        return added
    }

    private fun insert(count: Int): Int {
        // Android drops the writes of any app but the SMS app.
        if (!isLabEmulator() || !LabRole(context).isHeld()) return 0
        return seedMessages(count, System.currentTimeMillis()).count { message ->
            val row =
                ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, message.sender)
                    put(Telephony.Sms.BODY, message.body)
                    put(Telephony.Sms.DATE, message.receivedAtMillis)
                    put(Telephony.Sms.DATE_SENT, message.receivedAtMillis)
                    put(Telephony.Sms.READ, 1)
                    put(Telephony.Sms.SEEN, 1)
                }
            insertRow { context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, row) } > 0
        }
    }
}
