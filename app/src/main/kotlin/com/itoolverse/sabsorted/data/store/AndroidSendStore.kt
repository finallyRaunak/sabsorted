package com.itoolverse.sabsorted.data.store

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.provider.Telephony
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef

private const val SENT_SIDE = "type IN (2,4,5,6)"
private const val OUTBOX = "type=4"
private const val DRAFT = "type=3"
private val DRAFT_COLUMNS = arrayOf("_id", "thread_id", "address", "body", "date", "sub_id")

/** The SMS table by its collection address alone: a delete through a row's own address ignores the selection. */
internal interface SmsTable {
    /** The last segment of the address Android answers with, null when it gives none. */
    fun insert(values: Map<String, Any>): String?

    fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ): Int

    fun delete(
        selection: String,
        arguments: List<String>,
    ): Int

    /** The id and date of each row selected, by id. Throws when Android gives no answer. */
    fun stamps(
        selection: String,
        arguments: List<String>,
    ): List<Pair<Long, Long>>

    /** The drafts, newest first. Throws when Android gives no answer. */
    fun drafts(): List<StoreDraft>
}

private class ResolverSmsTable(
    private val resolver: ContentResolver,
) : SmsTable {
    override fun insert(values: Map<String, Any>) =
        resolver.insert(Telephony.Sms.CONTENT_URI, contentValues(values))?.lastPathSegment

    override fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ) = resolver.update(Telephony.Sms.CONTENT_URI, contentValues(values), selection, arguments.toTypedArray())

    override fun delete(
        selection: String,
        arguments: List<String>,
    ) = resolver.delete(Telephony.Sms.CONTENT_URI, selection, arguments.toTypedArray())

    override fun stamps(
        selection: String,
        arguments: List<String>,
    ): List<Pair<Long, Long>> {
        val columns = arrayOf("_id", "date")
        val cursor =
            resolver.query(Telephony.Sms.CONTENT_URI, columns, selection, arguments.toTypedArray(), "_id ASC")
                ?: throw NoCursorException()
        return cursor.use { buildList { while (it.moveToNext()) add(it.getLong(0) to it.getLong(1)) } }
    }

    override fun drafts(): List<StoreDraft> {
        val cursor =
            resolver.query(Telephony.Sms.CONTENT_URI, DRAFT_COLUMNS, DRAFT, null, "date DESC, _id DESC")
                ?: throw NoCursorException()
        return cursor.use { buildList { while (it.moveToNext()) add(it.draft()) } }
    }

    // In the order of DRAFT_COLUMNS.
    @Suppress("MagicNumber")
    private fun Cursor.draft() =
        StoreDraft(
            id = getLong(0),
            threadId = if (isNull(1)) null else getLong(1),
            address = getString(2).orEmpty(),
            body = getString(3).orEmpty(),
            dateMs = getLong(4),
            subId = if (isNull(5)) null else getInt(5).takeIf { it >= 0 },
        )

    private fun contentValues(values: Map<String, Any>) =
        ContentValues().apply {
            values.forEach { (column, value) ->
                when (value) {
                    is Int -> put(column, value)
                    is Long -> put(column, value)
                    else -> put(column, value.toString())
                }
            }
        }
}

/** A selection and its arguments. Numbers stand in the selection, text is passed beside it. */
private class Selection {
    private val clauses = mutableListOf<String>()
    val arguments = mutableListOf<String>()

    fun add(clause: String) = apply { clauses += clause }

    // "=" never matches an empty value.
    fun text(
        column: String,
        value: String,
    ) = apply {
        if (value.isEmpty()) {
            add("($column IS NULL OR $column='')")
        } else {
            add("$column=?")
            arguments += value
        }
    }

    fun message(sms: OutgoingSms) = add("date=${sms.dateMs}").text("address", sms.address).text("body", sms.body)

    override fun toString() = clauses.joinToString(" AND ")
}

/** [SendStore] over Android's telephony provider. What an error says is dropped, since it could quote a message. */
@Suppress("TooManyFunctions") // One for each thing asked of the store.
class AndroidSendStore internal constructor(
    private val table: SmsTable,
    private val access: SmsAccess,
) : SendStore {
    constructor(context: Context, access: SmsAccess) :
        this(ResolverSmsTable(context.applicationContext.contentResolver), access)

    override fun insertFailed(sms: OutgoingSms): Long {
        val values =
            mapOf(
                Telephony.Sms.ADDRESS to sms.address,
                Telephony.Sms.BODY to sms.body,
                Telephony.Sms.DATE to sms.dateMs,
                Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_FAILED,
                Telephony.Sms.READ to 1,
                Telephony.Sms.SEEN to 1,
                // Where none is written Android puts its default SIM, and the row would not be found again.
                Telephony.Sms.SUBSCRIPTION_ID to (sms.subId ?: -1),
            )
        // A refused insert answers with an address that ends in 0.
        val id = write { table.insert(values)?.toLongOrNull() }
        return id?.takeIf { it > 0 } ?: 0
    }

    override fun find(sms: OutgoingSms): StoreAnswer<List<Long>> {
        val sim = sms.subId?.let { "sub_id=$it" } ?: "(sub_id IS NULL OR sub_id<0)"
        val selection = Selection().message(sms).add(sim).add(SENT_SIDE)
        return answer { table.stamps(selection.toString(), selection.arguments).map { it.first } }
    }

    override fun findOnAnySim(sms: OutgoingSms): StoreAnswer<List<Long>> {
        val selection = Selection().message(sms).add(SENT_SIDE)
        return answer { table.stamps(selection.toString(), selection.arguments).map { it.first } }
    }

    override fun setBox(
        ref: MessageRef,
        sms: OutgoingSms,
        box: MessageBox,
        subId: Int?,
    ): Boolean {
        val type = typeOf(box)
        if (ref.kind != MessageKind.SMS || type == null) return false
        // Sent side only, so that a received message that took the id is never turned into one of ours.
        val selection = Selection().add("_id=${ref.id}").message(sms).add(SENT_SIDE)
        val sim = subId?.let { mapOf(Telephony.Sms.SUBSCRIPTION_ID to it) }.orEmpty()
        val values = mapOf(Telephony.Sms.TYPE to type) + sim
        return write { table.update(values, selection.toString(), selection.arguments) } == 1
    }

    override fun delete(
        ref: MessageRef,
        sms: OutgoingSms,
    ): StoreAnswer<Boolean> = deleteWhere(ref, Selection().add("_id=${ref.id}").message(sms))

    override fun deleteDraft(
        ref: MessageRef,
        sms: OutgoingSms,
    ): StoreAnswer<Boolean> = deleteWhere(ref, Selection().add("_id=${ref.id}").message(sms).add(DRAFT))

    override fun drafts(): StoreAnswer<List<StoreDraft>> = answer { table.drafts() }

    private fun deleteWhere(
        ref: MessageRef,
        selection: Selection,
    ): StoreAnswer<Boolean> {
        if (ref.kind != MessageKind.SMS) return StoreAnswer.Failed
        return answer {
            table.delete(selection.toString(), selection.arguments)
            // The count says nothing about why nothing went, so it is looked for.
            table.stamps(selection.toString(), selection.arguments).isEmpty()
        }
    }

    override fun outboxRows(): StoreAnswer<List<OutboxRow>> =
        answer {
            table.stamps(OUTBOX, emptyList()).map { (id, date) -> OutboxRow(MessageRef(MessageKind.SMS, id), date) }
        }

    private fun typeOf(box: MessageBox): Int? =
        when (box) {
            MessageBox.SENT -> Telephony.Sms.MESSAGE_TYPE_SENT
            MessageBox.OUTBOX -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
            MessageBox.FAILED -> Telephony.Sms.MESSAGE_TYPE_FAILED
            else -> null
        }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun <T> write(change: () -> T): T? =
        try {
            if (access.isReady()) change() else null
        } catch (e: Exception) {
            null
        }

    /** Access is asked for before and after: without it the store answers with less and raises no error. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun <T> answer(ask: () -> T): StoreAnswer<T> {
        if (!access.isReady()) return StoreAnswer.NoAccess
        val answer =
            try {
                StoreAnswer.Rows(ask())
            } catch (e: Exception) {
                StoreAnswer.Failed
            }
        return if (access.isReady()) answer else StoreAnswer.NoAccess
    }
}
