// The ways into Android's store that backup, restore and removal use, over the same tables as all else: what
// they write is read by receiving, sorting and sending, and the other way round.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.AddingTables
import com.itoolverse.sabsorted.data.store.CONTENT_PART_COLUMNS
import com.itoolverse.sabsorted.data.store.ContentPart
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.GUARD_COLUMNS
import com.itoolverse.sabsorted.data.store.RemovingStore
import com.itoolverse.sabsorted.data.store.Row
import com.itoolverse.sabsorted.data.store.RowGuard
import com.itoolverse.sabsorted.data.store.SimPlace
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.contentParts
import com.itoolverse.sabsorted.data.store.removalSelection
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/** For the app's own [com.itoolverse.sabsorted.data.store.AndroidAddingStore]. */
internal class PhoneAddingTables(
    private val phone: Phone,
    private val added: (kind: MessageKind, id: Long) -> Unit,
) : AddingTables {
    private val tables = phone.tables

    private fun put(
        table: String,
        values: Map<String, Any>,
    ): Long {
        phone.gate("add")
        val id = if (tables.refuses) 0 else tables.add(table, values)
        phone.gate("added")
        return id
    }

    override fun insertSms(values: Map<String, Any>): Long =
        put("sms", values + ("creator" to PACKAGE)).also { if (it > 0) added(MessageKind.SMS, it) }

    override fun insertMessage(values: Map<String, Any>): Long = put("pdu", values + ("creator" to PACKAGE))

    override fun insertAddress(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long = put("addr", values + ("msg_id" to mmsId))

    override fun insertPart(
        mmsId: Long,
        values: Map<String, Any>,
    ): Long = put("part", values + ("mid" to mmsId))

    override fun openOutput(partId: Long): OutputStream =
        object : ByteArrayOutputStream() {
            override fun close() {
                phone.gate("part")
                if (!tables.refuses) tables.change("UPDATE part SET data=? WHERE _id=$partId", listOf(toByteArray()))
            }
        }

    override fun messages(
        columns: Array<String>,
        selection: String,
        arguments: List<String>,
    ): List<Row> = tables.query("SELECT ${columns.joinToString()} FROM pdu WHERE $selection", arguments)

    override fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ): Int {
        phone.gate("move")
        if (tables.refuses) return 0
        val set = values.keys.joinToString { "$it=?" }
        val ids = tables.query("SELECT _id FROM pdu WHERE $selection", arguments).map { it.number("_id")!! }
        val changed = tables.change("UPDATE pdu SET $set WHERE $selection", values.values.toList() + arguments)
        if (changed > 0) ids.forEach { added(MessageKind.MMS, it) }
        phone.gate("moved")
        return changed
    }

    override fun delete(
        selection: String,
        arguments: List<String>,
    ): Int {
        phone.gate("deleteDraft")
        if (tables.refuses) return 0
        val ids = tables.query("SELECT _id FROM pdu WHERE $selection", arguments).map { it.number("_id")!! }
        ids.forEach { tables.removeWhole(MessageKind.MMS, it) }
        return ids.size
    }

    override fun threadOf(addresses: Set<String>): Long = tables.thread(addresses.sorted().joinToString(" "))
}

internal fun com.itoolverse.sabsorted.messaging.fake.FakeReceiveTables.removeWhole(
    kind: MessageKind,
    id: Long,
) {
    if (kind == MessageKind.MMS) {
        change("DELETE FROM part WHERE mid=$id")
        change("DELETE FROM addr WHERE msg_id=$id")
    }
    remove(kind, id)
}

/** The one delete, by the condition the app's own store uses. [asked] is the law, asked as the row goes. */
internal class PhoneRemovingStore(
    private val phone: Phone,
    private val asked: (StoredMessage) -> Unit,
) : RemovingStore {
    private val tables = phone.tables

    @Suppress("ReturnCount") // As the real store answers.
    override suspend fun guard(ref: MessageRef): RowGuard? {
        phone.long?.removing = ref
        phone.gate("guard")
        if (!phone.role) return null
        if (ref.kind == MessageKind.SMS) return RowGuard()
        return tables
            .query("SELECT _id, ${GUARD_COLUMNS.joinToString()} FROM pdu WHERE _id=${ref.id}")
            .singleOrNull()
            ?.let { row -> RowGuard(GUARD_COLUMNS.associateWith { row.text(it) }) }
    }

    override suspend fun delete(
        message: StoredMessage,
        guard: RowGuard,
    ): Boolean {
        phone.gate("delete")
        if (!phone.role || tables.refuses) return false
        val table = if (message.ref.kind == MessageKind.SMS) "sms" else "pdu"
        val (selection, arguments) = removalSelection(message, guard)
        val isThere = tables.query("SELECT _id FROM $table WHERE $selection", arguments).isNotEmpty()
        if (isThere) {
            asked(message)
            tables.removeWhole(message.ref.kind, message.ref.id)
        }
        phone.gate("deleted")
        return isThere
    }
}

internal class PhoneContentStore(
    private val phone: Phone,
) : ContentStore {
    private val tables = phone.tables

    override suspend fun parts(messageId: Long): StoreAnswer<List<ContentPart>> {
        phone.gate("parts")
        if (!phone.role) return StoreAnswer.NoAccess
        val columns = CONTENT_PART_COLUMNS.filter { it == "_id" || it == "seq" || it == "text" || it == "name" }
        val rows = tables.query("SELECT ${columns.joinToString()}, cl, name AS fn FROM part WHERE mid=$messageId")
        return StoreAnswer.Rows(contentParts(rows))
    }

    override fun open(part: ContentPart): InputStream {
        phone.gate("open")
        return ByteArrayInputStream(
            part.text?.toByteArray() ?: tables.bytes("SELECT data FROM part WHERE _id=${part.id}") ?: ByteArray(0),
        )
    }

    override suspend fun notices(): StoreAnswer<List<Long>> =
        if (!phone.role) {
            StoreAnswer.NoAccess
        } else {
            StoreAnswer.Rows(tables.query("SELECT _id FROM pdu WHERE m_type=130").map { it.number("_id")!! })
        }

    override suspend fun sim(subId: Int) = SimPlace(0, "SIM one")
}
