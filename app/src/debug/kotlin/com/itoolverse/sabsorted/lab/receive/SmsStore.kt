// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.provider.Telephony.Sms
import com.itoolverse.sabsorted.lab.insertRow
import com.itoolverse.sabsorted.lab.isLabEmulator
import com.itoolverse.sabsorted.lab.labDirectory
import java.io.File

/** A row of Android's inbox. Its arrival time is the store's `date`. */
class StoredSms(
    val id: Long,
    val sms: IncomingSms,
    /** Another app inserted it, as far as that can be told. */
    val anothers: Boolean = false,
) {
    override fun toString() = "StoredSms(id=$id)"
}

/** Android's message store, as far as receiving needs it. */
@Suppress("TooManyFunctions")
interface SmsStore {
    /** The id of the new inbox row, unread. 0 when the store refused it. */
    fun insert(
        sms: IncomingSms,
        seen: Boolean,
    ): Long

    fun markSeen(id: Long): Boolean

    /** For a message whose alert is gone with nothing in its place. */
    fun markUnseen(
        id: Long,
        arrivedAt: Long,
    )

    /** The same, for the row of a held message: it is known by its arrival time alone. */
    fun markUnseenArrived(arrivedAt: Long)

    /** The id of a row with this sender, text, arrival time, sent time and SIM, not in [except], or 0. */
    fun find(
        sms: IncomingSms,
        except: Set<Long> = emptySet(),
    ): Long

    fun contains(sms: IncomingSms): Boolean = find(sms) > 0

    /** A row with this sender, text, sent time and SIM arrived at [since] or later. */
    fun arrivedSince(
        sms: IncomingSms,
        since: Long,
    ): Boolean

    /** The inbox rows that are neither seen nor read. */
    fun unseen(): List<StoredSms>

    fun isUnseen(id: Long): Boolean

    /** The store holds a message that this app inserted. */
    fun savedByUs(): Boolean

    /** Another row than [id] with this sender, text and sent time is seen. A sent time of 0 never is. */
    fun alertedRepeat(
        sms: IncomingSms,
        id: Long,
    ): Boolean
}

private const val UNSEEN = "${Sms.SEEN}=0 AND ${Sms.READ}=0"

// The columns of a query, in the order asked for.
private const val ID = 0
private const val ADDRESS = 1
private const val BODY = 2
private const val DATE = 3
private const val DATE_SENT = 4
private const val SIM = 5
private const val CREATOR = 6

// There once an insert of our own has been read back with our name in `creator`.
private const val CREATOR_WORKS = "creator_works"

@Suppress("TooManyFunctions")
class AndroidSmsStore(
    context: Context,
) : SmsStore {
    private val context = context.applicationContext
    private val resolver get() = context.contentResolver
    private val creatorWorks = File(labDirectory(this.context), CREATOR_WORKS)

    override fun insert(
        sms: IncomingSms,
        seen: Boolean,
    ): Long {
        if (!isLabEmulator()) return 0
        val row =
            ContentValues().apply {
                put(Sms.ADDRESS, sms.sender)
                put(Sms.BODY, sms.body)
                put(Sms.DATE, sms.arrivedAt)
                put(Sms.DATE_SENT, sms.sentAt)
                put(Sms.READ, 0)
                put(Sms.SEEN, if (seen) 1 else 0)
                if (sms.subId >= 0) put(Sms.SUBSCRIPTION_ID, sms.subId)
            }
        val id = insertRow { resolver.insert(Sms.Inbox.CONTENT_URI, row) }
        if (id > 0) survive { proveCreator(id) }
        return id
    }

    // `creator` may silence a row only where it is known to name us on a row of our own.
    private fun proveCreator(id: Long) {
        if (creatorWorks.exists()) return
        val own = count("${Sms._ID}=? AND ${Sms.CREATOR}=?", id.toString(), context.packageName)
        if (own > 0) creatorWorks.createNewFile()
    }

    override fun savedByUs(): Boolean = count("${Sms.CREATOR}=?", context.packageName) > 0

    private fun count(
        selection: String,
        vararg values: String,
    ): Int {
        val columns = arrayOf(Sms._ID)
        val cursor = resolver.query(Sms.CONTENT_URI, columns, selection, arrayOf(*values), null)
        return checkNotNull(cursor) { "lab" }.use { it.count }
    }

    override fun markSeen(id: Long): Boolean {
        if (!isLabEmulator()) return false
        val values = ContentValues().apply { put(Sms.SEEN, 1) }
        return resolver.update(ContentUris.withAppendedId(Sms.CONTENT_URI, id), values, null, null) == 1
    }

    override fun markUnseen(
        id: Long,
        arrivedAt: Long,
    ) = unsee("${Sms._ID}=? AND ${Sms.DATE}=?", id, arrivedAt)

    override fun markUnseenArrived(arrivedAt: Long) = unsee("${Sms.DATE}=?", arrivedAt)

    // The inbox address alone does not narrow an update, so the type is asked for by name.
    private fun unsee(
        selection: String,
        vararg values: Long,
    ) {
        if (!isLabEmulator()) return
        resolver.update(
            Sms.Inbox.CONTENT_URI,
            ContentValues().apply { put(Sms.SEEN, 0) },
            "$selection AND ${Sms.READ}=0 AND ${Sms.TYPE}=${Sms.MESSAGE_TYPE_INBOX}",
            values.map(Long::toString).toTypedArray(),
        )
    }

    override fun find(
        sms: IncomingSms,
        except: Set<Long>,
    ): Long {
        val selection = "${Sms.ADDRESS}=? AND ${Sms.BODY}=? AND ${Sms.DATE}=? AND ${Sms.DATE_SENT}=?"
        val values = listOf(sms.sender, sms.body, sms.arrivedAt.toString(), sms.sentAt.toString())
        val bySim = sms.subId >= 0
        return query(
            if (bySim) "$selection AND ${Sms.SUBSCRIPTION_ID}=?" else selection,
            if (bySim) values + sms.subId.toString() else values,
        ).firstOrNull { it.id !in except }?.id ?: 0
    }

    override fun arrivedSince(
        sms: IncomingSms,
        since: Long,
    ): Boolean {
        val selection = "${Sms.ADDRESS}=? AND ${Sms.BODY}=? AND ${Sms.DATE_SENT}=? AND ${Sms.DATE}>=?"
        val values = listOf(sms.sender, sms.body, sms.sentAt.toString(), since.toString())
        val bySim = sms.subId >= 0
        return query(
            if (bySim) "$selection AND ${Sms.SUBSCRIPTION_ID}=?" else selection,
            if (bySim) values + sms.subId.toString() else values,
        ).isNotEmpty()
    }

    override fun unseen(): List<StoredSms> = query(UNSEEN, emptyList())

    override fun isUnseen(id: Long): Boolean = query("${Sms._ID}=? AND $UNSEEN", listOf(id.toString())).isNotEmpty()

    override fun alertedRepeat(
        sms: IncomingSms,
        id: Long,
    ): Boolean {
        if (sms.sentAt == 0L) return false
        val selection =
            "${Sms.ADDRESS}=? AND ${Sms.BODY}=? AND ${Sms.DATE_SENT}=? AND ${Sms.SEEN}=1 AND ${Sms._ID}!=?"
        return query(selection, listOf(sms.sender, sms.body, sms.sentAt.toString(), id.toString())).isNotEmpty()
    }

    private fun query(
        selection: String,
        values: List<String>,
    ): List<StoredSms> {
        val columns =
            arrayOf(Sms._ID, Sms.ADDRESS, Sms.BODY, Sms.DATE, Sms.DATE_SENT, Sms.SUBSCRIPTION_ID, Sms.CREATOR)
        val cursor = resolver.query(Sms.Inbox.CONTENT_URI, columns, selection, values.toTypedArray(), null)
        // No cursor is a failed query, not an empty one.
        return checkNotNull(cursor) { "lab" }.use { rows -> List(rows.count) { rows.row(it) } }
    }

    private fun Cursor.row(position: Int): StoredSms {
        moveToPosition(position)
        val sms =
            IncomingSms(
                sender = getString(ADDRESS).orEmpty(),
                body = getString(BODY).orEmpty(),
                arrivedAt = getLong(DATE),
                sentAt = getLong(DATE_SENT),
                subId = if (isNull(SIM)) -1 else getInt(SIM),
            )
        val creator = getString(CREATOR)
        val anothers = !creator.isNullOrEmpty() && creator != context.packageName && creatorWorks.exists()
        return StoredSms(getLong(ID), sms, anothers)
    }
}
