// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.provider.Telephony
import androidx.core.net.toUri
import com.itoolverse.sabsorted.data.identity.LATE_MS
import com.itoolverse.sabsorted.data.identity.OWN_ADDRESS_TOKEN
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.MessageHandle
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** No page and no list of ids is longer. */
private const val MAX_PAGE = 500
private const val MILLIS_IN_SECOND = 1_000
private const val LATE_SECONDS = LATE_MS / 1_000

// Sent, outbox, failed and, for an SMS, queued. Not drafts, which were never sent.
private const val SMS_WRITTEN = "type IN (2,4,5,6)"
private const val MMS_WRITTEN = "msg_box IN (2,4,5)"

/** A row of either table before the rest of the message is read. */
private class Head<T>(
    val at: StorePosition.At,
    /** Null when the message has gone since. */
    val load: () -> T?,
)

/** [MessageStore] over Android's telephony provider. */

@Suppress("TooManyFunctions") // One for each thing asked of the store.
class AndroidMessageStore(
    context: Context,
    private val access: SmsAccess,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Runs between reading what is to be marked and marking it, for a test to change the store there. */
    private val beforeMarking: () -> Unit = {},
) : MessageStore {
    private val resolver = context.applicationContext.contentResolver

    override suspend fun newestFirst(
        after: StorePosition,
        limit: Int,
    ): StoreAnswer<StorePage> =
        answer {
            val page = page(after, limit, SMS_COLUMNS, MMS_COLUMNS, ::smsMessage, ::wholeMms)
            StorePage(page.items.mapNotNull { it.load() }, page.next, page.isLast)
        }

    override suspend fun newestStubs(
        after: StorePosition,
        limit: Int,
    ): StoreAnswer<StubPage> =
        answer {
            val page = page(after, limit, SMS_STUB_COLUMNS, MMS_STUB_COLUMNS, ::smsStub, ::mmsStub)
            StubPage(page.items.mapNotNull { it.load() }, page.next, page.isLast)
        }

    /**
     * One page of heads. The row of an SMS is read into its message at once, while the cursor is open; what
     * else a picture message needs is read only for those that made the page.
     */
    @Suppress("LongParameterList") // What differs between the two kinds.
    private fun <T> page(
        after: StorePosition,
        limit: Int,
        smsColumns: Array<String>,
        mmsColumns: Array<String>,
        sms: (Row) -> T,
        mms: (Row) -> T?,
    ): MergedPage<Head<T>> {
        val size = limit.coerceIn(0, MAX_PAGE)
        // One row more than the page, to know whether it is the last.
        val max = size + 1
        val smsOrder = "${newestFirstOrder(MessageKind.SMS)} LIMIT $max"
        val mmsOrder = "${newestFirstOrder(MessageKind.MMS)} LIMIT $max"
        val smsHeads =
            resolver.rows(SMS_URI, smsColumns, afterSelection(MessageKind.SMS, after.sms), smsOrder, max) {
                val message = sms(it)
                Head(StorePosition.At(it.number("date") ?: 0, it.id)) { message }
            }
        val mmsSelection = mmsWhere(afterSelection(MessageKind.MMS, after.mms))
        val mmsHeads =
            resolver.rows(MMS_URI, mmsColumns, mmsSelection, mmsOrder, max) {
                val row = it.copied(mmsColumns)
                Head(StorePosition.At(mmsStub(row).dateMs, row.id)) { mms(row) }
            }
        return mergePage(smsHeads, mmsHeads, after, size) { it.at }
    }

    // The store picks them out, so that only these few come through the cursor.
    override suspend fun sentLater(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): StoreAnswer<List<MessageStub>> =
        answer {
            val size = limit.coerceIn(0, MAX_PAGE)
            val order = "_id ASC LIMIT $size"
            when (kind) {
                MessageKind.SMS -> {
                    val late = "_id>$afterId AND date_sent>date+$LATE_MS"
                    resolver.rows(SMS_URI, SMS_STUB_COLUMNS, late, order, size, ::smsStub)
                }

                MessageKind.MMS -> {
                    val late = mmsWhere("_id>$afterId AND date_sent>date+$LATE_SECONDS")
                    resolver.rows(MMS_URI, MMS_STUB_COLUMNS, late, order, size, ::mmsStub)
                }
            }
        }

    override suspend fun readAt(
        kind: MessageKind,
        dateMs: Long,
    ): StoreAnswer<List<StoredMessage>> =
        answer {
            val selection = atSelection(kind, dateMs)
            if (selection == null) emptyList() else messages(kind, selection)
        }

    override suspend fun readInSecond(
        kind: MessageKind,
        secondMs: Long,
    ): StoreAnswer<List<StoredMessage>> = answer { messages(kind, secondSelection(kind, secondMs)) }

    override suspend fun stubs(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): StoreAnswer<List<MessageStub>> =
        answer {
            val size = limit.coerceIn(0, MAX_PAGE)
            val order = "_id ASC LIMIT $size"
            val after = "_id>$afterId"
            when (kind) {
                MessageKind.SMS -> resolver.rows(SMS_URI, SMS_STUB_COLUMNS, after, order, size, ::smsStub)
                MessageKind.MMS -> resolver.rows(MMS_URI, MMS_STUB_COLUMNS, mmsWhere(after), order, size, ::mmsStub)
            }
        }

    override suspend fun stubsAt(refs: Collection<MessageRef>): StoreAnswer<List<MessageStub>> =
        answer { byKindAndIds(refs).flatMap { (kind, ids) -> stubsOf(kind, ids) } }

    private fun stubsOf(
        kind: MessageKind,
        ids: Set<Long>,
    ): List<MessageStub> =
        when (kind) {
            MessageKind.SMS -> {
                resolver.rows(SMS_URI, SMS_STUB_COLUMNS, idSelection(ids), null, read = onlyOf(ids, ::smsStub))
            }

            MessageKind.MMS -> {
                val selection = mmsWhere(idSelection(ids))
                resolver.rows(MMS_URI, MMS_STUB_COLUMNS, selection, null, read = onlyOf(ids, ::mmsStub))
            }
        }

    override suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> =
        answer { byKindAndIds(refs).flatMap { (kind, ids) -> messages(kind, idSelection(ids), ids) } }

    override suspend fun readParties(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> =
        answer { byKindAndIds(refs).flatMap { (kind, ids) -> resolver.partiesOf(kind, ids, idSelection(ids)) } }

    override suspend fun highestIds(): StoreAnswer<HighestIds> =
        answer {
            fun highest(
                uri: Uri,
                selection: String?,
            ) = resolver.rows(uri, arrayOf("_id"), selection, "_id DESC LIMIT 1", 1) { it.id }.firstOrNull() ?: 0
            HighestIds(highest(SMS_URI, null), highest(MMS_URI, MMS_MESSAGES))
        }

    override suspend fun count(): StoreAnswer<Int> =
        answer { resolver.rowCount(SMS_URI, null) + resolver.rowCount(MMS_URI, MMS_MESSAGES) }

    override suspend fun writtenTo(): StoreAnswer<Set<String>> =
        answer {
            val addresses = mutableSetOf<String>()
            everyPage(SMS_URI, arrayOf("_id", "address"), SMS_WRITTEN) { row ->
                addresses += listOfNotNull(row.text("address"))
            }
            everyPage(MMS_URI, arrayOf("_id"), mmsWhere(MMS_WRITTEN)) { row ->
                addresses += resolver.addressesOf(row.id).filter { it.role != PartyRole.FROM }.map { it.address }
            }
            addresses.filterNotTo(mutableSetOf()) { it.equals(OWN_ADDRESS_TOKEN, ignoreCase = true) }
        }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote the message.
    override fun insertIncoming(sms: NewSms): Long =
        try {
            if (access.isReady()) savedId(sms) else 0
        } catch (e: Exception) {
            0
        }

    private fun savedId(sms: NewSms): Long {
        val values =
            ContentValues().apply {
                put(Telephony.Sms.ADDRESS, sms.sender)
                put(Telephony.Sms.BODY, sms.body)
                put(Telephony.Sms.DATE, sms.arrivedAtMs)
                sms.sentAtMs?.let { put(Telephony.Sms.DATE_SENT, it) }
                sms.subId?.let { put(Telephony.Sms.SUBSCRIPTION_ID, it) }
                put(Telephony.Sms.READ, 0)
                put(Telephony.Sms.SEEN, 0)
            }
        // A refused insert answers with an address that ends in 0.
        val id = resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)?.lastPathSegment?.toLongOrNull()
        return id?.takeIf { it > 0 } ?: 0
    }

    override suspend fun setRead(
        messages: Collection<MessageHandle>,
        read: Boolean,
        ownNumbers: OwnNumbers,
    ): StoreAnswer<Int> =
        answer {
            val prints = messages.groupBy({ it.ref }, { it.exactPrint })
            byKindAndIds(prints.keys).sumOf { (kind, ids) ->
                // Those marked already are left out first: reading a message whole reads all its parts.
                val differing = stubsOf(kind, ids).filter { it.isRead != read }.mapTo(mutableSetOf()) { it.ref.id }
                val unmarked =
                    if (differing.isEmpty()) {
                        emptyList()
                    } else {
                        messages(
                            kind,
                            idSelection(differing),
                            differing,
                        )
                    }
                val shown =
                    unmarked.filter { message ->
                        prints[message.ref].orEmpty().any { isPrintOf(it, message, ownNumbers) }
                    }
                beforeMarking()
                shown.sumOf { markRead(it, read) }
            }
        }

    // What was read a moment ago stands in the condition of the update, so that a message that has taken the id
    // since is not touched.
    private fun markRead(
        message: StoredMessage,
        read: Boolean,
    ): Int {
        val values = ContentValues().apply { put("read", if (read) 1 else 0) }
        val differing = if (read) "(read IS NULL OR read!=1)" else "read=1"
        val arguments = mutableListOf<String>()

        fun holds(
            column: String,
            value: String,
        ) = if (value.isEmpty()) {
            "($column IS NULL OR $column='')"
        } else {
            arguments += value
            "$column=?"
        }
        val id = "_id=${message.ref.id}"
        val (uri, selection) =
            if (message.ref.kind == MessageKind.SMS) {
                val address =
                    message.parties
                        .firstOrNull()
                        ?.address
                        .orEmpty()
                val content = "${holds("address", address)} AND ${holds("body", message.body)}"
                SMS_URI to "$id AND date=${message.dateMs} AND $content"
            } else {
                // The table of picture messages counts in seconds.
                MMS_URI to mmsWhere("$id AND date=${message.dateMs / MILLIS_IN_SECOND}")
            }
        return resolver.update(uri, values, "$selection AND $differing", arguments.toTypedArray())
    }

    override fun changes(): Flow<Unit> =
        changeSignals { onChange ->
            val observer =
                object : ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) = onChange()
                }
            Registration(
                register = {
                    listOf("content://mms-sms/", "content://sms", "content://mms").forEach {
                        resolver.registerContentObserver(it.toUri(), true, observer)
                    }
                },
                unregister = { resolver.unregisterContentObserver(observer) },
            )
        }

    /** The ids of [refs] by kind, at most 500 in each group. */
    private fun byKindAndIds(refs: Collection<MessageRef>): List<Pair<MessageKind, Set<Long>>> =
        refs.distinct().groupBy { it.kind }.flatMap { (kind, ofKind) ->
            ofKind.chunked(MAX_PAGE).map { chunk -> kind to chunk.mapTo(mutableSetOf()) { it.id } }
        }

    private fun idSelection(ids: Set<Long>) = ids.joinToString(",", "_id IN (", ")")

    private fun messages(
        kind: MessageKind,
        selection: String,
        asked: Set<Long>? = null,
    ): List<StoredMessage> =
        when (kind) {
            MessageKind.SMS -> {
                resolver.rows(SMS_URI, SMS_COLUMNS, selection, null, read = onlyOf(asked, ::smsMessage))
            }

            MessageKind.MMS -> {
                resolver
                    .rows(
                        MMS_URI,
                        MMS_COLUMNS,
                        mmsWhere(selection),
                        null,
                        read = onlyOf(asked) { it.copied(MMS_COLUMNS) },
                    ).mapNotNull(::wholeMms)
            }
        }

    private fun wholeMms(row: Row): StoredMessage? {
        val parts =
            resolver.rows("content://mms/${row.id}/part".toUri(), PART_COLUMNS, null, "seq, _id", read = ::partRow)
        val stored = storedParts(parts) { resolver.openInputStream("content://mms/part/$it".toUri()) }
        return wholeMmsOf(row, resolver.addressesOf(row.id), stored) {
            resolver.rowCount(MMS_URI, mmsWhere("_id=${row.id}")) > 0
        }
    }

    private fun everyPage(
        uri: Uri,
        columns: Array<String>,
        selection: String,
        each: (Row) -> Unit,
    ) {
        var last = Long.MIN_VALUE
        do {
            val order = "_id ASC LIMIT $MAX_PAGE"
            val rows = resolver.rows(uri, columns, "$selection AND _id>$last", order, MAX_PAGE) { it.copied(columns) }
            rows.forEach(each)
            last = rows.lastOrNull()?.id ?: last
        } while (rows.size == MAX_PAGE)
    }

    /** Access is asked for before and after: without it the store answers with less and raises no error. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote a message.
    private suspend fun <T> answer(query: () -> T): StoreAnswer<T> =
        withContext(dispatcher) {
            if (!access.isReady()) return@withContext StoreAnswer.NoAccess
            val answer =
                try {
                    StoreAnswer.Rows(query())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    StoreAnswer.Failed
                }
            if (access.isReady()) answer else StoreAnswer.NoAccess
        }
}
