package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MMS_COLUMNS
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.mmsMessage
import com.itoolverse.sabsorted.data.store.mmsParties
import com.itoolverse.sabsorted.data.store.partRow
import com.itoolverse.sabsorted.data.store.storedParts

/** The reads of whole picture messages over the tables of [android], made as the app's own reader makes them. */
internal class TablesMessageStore(
    private val android: FakeReceiveTables,
    private val tables: FakeFetchedTables,
    private val phone: MadePhone,
) : MessageStore by FakeMessageStore() {
    var failsRead = false
    var failsReadAt = false

    override suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> =
        if (failsRead) {
            StoreAnswer.Failed
        } else {
            answer(refs.filter { it.kind == MessageKind.MMS }.flatMap { whole("_id=${it.id}") })
        }

    override suspend fun readAt(
        kind: MessageKind,
        dateMs: Long,
    ): StoreAnswer<List<StoredMessage>> =
        if (failsReadAt) StoreAnswer.Failed else answer(whole("date=${dateMs / 1_000}"))

    private fun answer(messages: List<StoredMessage>): StoreAnswer<List<StoredMessage>> =
        if (phone.ready) StoreAnswer.Rows(messages) else StoreAnswer.NoAccess

    fun whole(selection: String): List<StoredMessage> =
        android.query("SELECT ${MMS_COLUMNS.joinToString()} FROM pdu WHERE $selection").map { row ->
            val id = row.number("_id")!!
            val parts = tables.parts(id).map(::partRow)
            mmsMessage(row, mmsParties(tables.addresses(id)), storedParts(parts, tables::openPart))
        }

    /** Every picture message row, whatever its box. */
    fun all(): List<StoredMessage> = whole("1")
}
