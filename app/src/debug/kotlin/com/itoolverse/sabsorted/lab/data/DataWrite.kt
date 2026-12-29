// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Puts made-up messages into Android's store and takes out again only what it put in. It notes their ids.

package com.itoolverse.sabsorted.lab.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import com.itoolverse.sabsorted.lab.LabRole
import com.itoolverse.sabsorted.lab.insertRow
import com.itoolverse.sabsorted.lab.isLabEmulator
import java.io.File

private const val BATCH = 500
private const val SMS_INBOX = 1
private const val SMS_SENT = 2

internal class Written(
    val ref: String,
    val isPicture: Boolean,
)

internal class DataWriter(
    context: Context,
) {
    private val context = context.applicationContext
    private val resolver = this.context.contentResolver
    private val filled = File(dataDirectory(this.context), "filled.txt")
    private val pictures by lazy { PictureInserter(this.context) }
    private val threads = HashMap<String, Long>()

    private fun isAllowed() = isLabEmulator() && LabRole(context).isHeld()

    /** Returns how many were written; [progress] is told after each batch. */
    fun write(
        messages: Sequence<Filled>,
        progress: (Int) -> Unit = {},
    ): Int {
        check(isAllowed())
        var written = 0
        messages.chunked(BATCH).forEach { batch ->
            val (pictures, texts) = batch.partition { it.isPicture }
            val refs = insertTexts(texts) + pictures.mapNotNull { this.pictures.insert(it) }
            filled.appendText(refs.joinToString("") { "$it\n" })
            written += refs.size
            progress(written)
        }
        return written
    }

    /** One message, for a probe that must know its id. */
    fun one(message: Filled): Written {
        check(isAllowed())
        val written =
            if (message.isPicture) {
                Written(checkNotNull(pictures.insert(message)), true)
            } else {
                Written("s" + checkNotNull(insertText(message)), false)
            }
        filled.appendText(written.ref + "\n")
        return written
    }

    // The provider gives no ids for a batch: they are the ids above what was there before it.
    private fun insertTexts(texts: List<Filled>): List<String> {
        if (texts.isEmpty()) return emptyList()
        val before = resolver.highestSms()
        resolver.bulkInsert(Telephony.Sms.CONTENT_URI, texts.map(::smsValues).toTypedArray())
        return resolver.idsAbove(before).map { "s$it" }
    }

    private fun insertText(message: Filled): Long? =
        insertRow { resolver.insert(Telephony.Sms.CONTENT_URI, smsValues(message)) }.takeIf { it > 0 }

    private fun smsValues(message: Filled) =
        ContentValues().apply {
            put("address", message.address)
            put("body", message.body)
            put("date", message.dateMs)
            put("date_sent", message.dateMs)
            put("type", if (message.incoming) SMS_INBOX else SMS_SENT)
            put("read", 1)
            put("seen", 1)
            // Given, so that the provider does not look the thread up for every row.
            put(
                "thread_id",
                threads.getOrPut(message.address) {
                    Telephony.Threads.getOrCreateThreadId(context, setOf(message.address))
                },
            )
        }

    /** Removes the message at [ref], only if it was put in here. */
    fun remove(ref: String): Int {
        check(isAllowed() && ref in noted())
        return delete(ref.first(), listOf(ref.drop(1).toLong()))
    }

    private fun noted(): List<String> =
        if (filled.exists()) filled.readLines().filter { it.length > 1 } else emptyList()

    /** Removes what was put in, and nothing else. Returns how many rows went. */
    fun empty(): Int {
        check(isAllowed())
        var removed = 0
        noted().groupBy { it.first() }.forEach { (kind, refs) ->
            refs.map { it.drop(1).toLong() }.chunked(BATCH).forEach { removed += delete(kind, it) }
        }
        filled.delete()
        return removed
    }

    private fun delete(
        kind: Char,
        ids: List<Long>,
    ): Int {
        val selection = ids.joinToString(",", "_id IN (", ")")
        if (kind == 's') return resolver.delete(Telephony.Sms.CONTENT_URI, selection, null)
        return ids.sumOf { resolver.delete(ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, it), null, null) }
    }
}

private fun ContentResolver.highestSms(): Long =
    checkNotNull(
        query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), null, null, "_id DESC LIMIT 1"),
    ).use { if (it.moveToFirst()) it.getLong(0) else 0 }

private fun ContentResolver.idsAbove(id: Long): List<Long> =
    checkNotNull(query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "_id > $id", null, "_id")).use {
        buildList { while (it.moveToNext()) add(it.getLong(0)) }
    }
