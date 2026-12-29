// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import com.itoolverse.sabsorted.lab.insertRow
import com.itoolverse.sabsorted.lab.isLabEmulator

/** M-Notification.ind, the type of a picture message that still waits on the server. */
private const val NOTICE_TYPE = 130

/** A row of Android's store as a probe reads it back. */
class ProbedSms(
    val address: String,
    val body: String,
    val date: Long,
    val dateSent: Long,
    val seen: Int,
) {
    override fun toString() = "ProbedSms(seen=$seen)"
}

/**
 * Plain writes and reads of Android's message store, for the store probes on a device. Writes
 * happen on an emulator alone. The caller removes what it added, by the ids returned here.
 */
class StoreProbes(
    context: Context,
) {
    private val resolver = context.applicationContext.contentResolver

    /** What Android answers to the insert, which is not yet a sign that a row was written. */
    @Suppress("LongParameterList")
    fun insertSmsAnswer(
        address: String,
        body: String,
        date: Long,
        dateSent: Long,
        seen: Boolean,
        read: Boolean = true,
    ): Uri? {
        if (!isLabEmulator()) return null
        val row =
            ContentValues().apply {
                put(Sms.ADDRESS, address)
                put(Sms.BODY, body)
                put(Sms.DATE, date)
                put(Sms.DATE_SENT, dateSent)
                put(Sms.READ, if (read) 1 else 0)
                put(Sms.SEEN, if (seen) 1 else 0)
            }
        return resolver.insert(Sms.Inbox.CONTENT_URI, row)
    }

    /** A picture notice in the inbox, already seen. Returns its id, or 0 when it was refused. */
    fun insertNotice(
        dateSeconds: Long,
        subject: String,
        transactionId: String,
        location: String,
    ): Long {
        if (!isLabEmulator()) return 0
        val row =
            ContentValues().apply {
                put(Mms.DATE, dateSeconds)
                put(Mms.SUBJECT, subject)
                put(Mms.TRANSACTION_ID, transactionId)
                put(Mms.CONTENT_LOCATION, location)
                put(Mms.MESSAGE_TYPE, NOTICE_TYPE)
                put(Mms.MESSAGE_BOX, Mms.MESSAGE_BOX_INBOX)
                put(Mms.READ, 1)
                put(Mms.SEEN, 1)
            }
        return insertRow { resolver.insert(Mms.Inbox.CONTENT_URI, row) }
    }

    fun sms(id: Long): ProbedSms? {
        val columns = arrayOf(Sms.ADDRESS, Sms.BODY, Sms.DATE, Sms.DATE_SENT, Sms.SEEN)
        val cursor = resolver.query(ContentUris.withAppendedId(Sms.CONTENT_URI, id), columns, null, null, null)
        // No cursor is a failed query, not a missing row.
        return checkNotNull(cursor) { "lab" }.use {
            var column = 0
            if (!it.moveToFirst()) {
                null
            } else {
                ProbedSms(
                    address = it.getString(column++).orEmpty(),
                    body = it.getString(column++).orEmpty(),
                    date = it.getLong(column++),
                    dateSent = it.getLong(column++),
                    seen = it.getInt(column),
                )
            }
        }
    }

    fun smsExists(id: Long): Boolean = count(ContentUris.withAppendedId(Sms.CONTENT_URI, id)) > 0

    fun noticeExists(id: Long): Boolean = count(ContentUris.withAppendedId(Mms.CONTENT_URI, id)) > 0

    /** The rows with exactly this text. */
    fun smsWithBody(body: String): Int = count(Sms.CONTENT_URI, "${Sms.BODY}=?", listOf(body))

    fun highestSmsId(): Long {
        val cursor = resolver.query(Sms.CONTENT_URI, arrayOf(Sms._ID), null, null, "${Sms._ID} DESC")
        return checkNotNull(cursor) { "lab" }.use { if (it.moveToFirst()) it.getLong(0) else 0 }
    }

    /** The number of rows Android says it removed. */
    fun delete(
        uri: Uri,
        selection: String? = null,
        values: List<String> = emptyList(),
    ): Int {
        if (!isLabEmulator()) return 0
        return resolver.delete(uri, selection, values.toTypedArray().takeIf { selection != null })
    }

    private fun count(
        uri: Uri,
        selection: String? = null,
        values: List<String> = emptyList(),
    ): Int {
        val cursor = resolver.query(uri, null, selection, values.toTypedArray().takeIf { selection != null }, null)
        return checkNotNull(cursor) { "lab" }.use { it.count }
    }
}
