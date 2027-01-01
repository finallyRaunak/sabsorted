// The two ways into Android's store that the made-up tables have no class for yet, over those same tables.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.SMS_COLUMNS
import com.itoolverse.sabsorted.data.store.SmsTable
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StoreDraft
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.data.store.smsMessage
import com.itoolverse.sabsorted.messaging.fake.TablesMessageStore
import kotlinx.coroutines.flow.emptyFlow

internal class SmsColumns(
    private val phone: Phone,
) : SmsTable {
    private val tables = phone.tables

    override fun insert(values: Map<String, Any>): String? =
        if (tables.refuses) null else tables.add("sms", values).toString()

    override fun update(
        values: Map<String, Any>,
        selection: String,
        arguments: List<String>,
    ): Int {
        if (tables.refuses) return 0
        val set = values.keys.joinToString { "$it=?" }
        return tables.change("UPDATE sms SET $set WHERE $selection", values.values.toList() + arguments)
    }

    override fun delete(
        selection: String,
        arguments: List<String>,
    ): Int = if (tables.refuses) 0 else tables.change("DELETE FROM sms WHERE $selection", arguments)

    override fun stamps(
        selection: String,
        arguments: List<String>,
    ): List<Pair<Long, Long>> =
        tables
            .query("SELECT _id, date FROM sms WHERE $selection ORDER BY _id", arguments)
            .map { it.number("_id")!! to it.number("date")!! }

    override fun drafts(): List<StoreDraft> =
        tables.query("SELECT * FROM sms WHERE type=3 ORDER BY date DESC, _id DESC").map {
            StoreDraft(
                id = it.number("_id")!!,
                threadId = it.number("thread_id"),
                address = it.text("address").orEmpty(),
                body = it.text("body").orEmpty(),
                dateMs = it.number("date") ?: 0,
                subId = it.number("sub_id")?.takeIf { sim -> sim >= 0 }?.toInt(),
            )
        }
}

/** Every read is made of the tables as they are at that moment. */
internal class StoreMessages(
    private val phone: Phone,
) : MessageStore by FakeMessageStore() {
    private val pictures = TablesMessageStore(phone.tables, phone.fetched, phone.made)

    fun sms(): List<StoredMessage> =
        phone.tables.query("SELECT ${SMS_COLUMNS.joinToString()} FROM sms").map(::smsMessage)

    fun all(): List<StoredMessage> = sms() + pictures.whole("m_type IN (128,130,132)")

    // A place in the long work where something can happen between two of its reads.
    private fun page() {
        if (phone.long != null) phone.gate("page")
    }

    private fun now(): FakeMessageStore =
        FakeMessageStore().also {
            it.ready = phone.role
            all().forEach(it::add)
        }

    override suspend fun newestFirst(
        after: StorePosition,
        limit: Int,
    ) = now().newestFirst(after, limit)

    override suspend fun newestStubs(
        after: StorePosition,
        limit: Int,
    ) = now().newestStubs(after, limit)

    override suspend fun sentLater(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ) = now().sentLater(kind, afterId, limit)

    override suspend fun readAt(
        kind: MessageKind,
        dateMs: Long,
    ) = now().readAt(kind, dateMs)

    override suspend fun readInSecond(
        kind: MessageKind,
        secondMs: Long,
    ) = now().readInSecond(kind, secondMs)

    override suspend fun stubs(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ) = now().stubs(kind, afterId, limit).also { page() }

    override suspend fun stubsAt(refs: Collection<MessageRef>) = now().stubsAt(refs)

    override suspend fun read(refs: Collection<MessageRef>) = now().read(refs).also { page() }

    override suspend fun readParties(refs: Collection<MessageRef>) = now().readParties(refs)

    override suspend fun highestIds() = now().highestIds()

    override suspend fun count() = now().count()

    override suspend fun writtenTo() = now().writtenTo()

    override fun insertIncoming(sms: NewSms): Long = error("receiving writes through its own store")

    override suspend fun setRead(
        messages: Collection<MessageHandle>,
        read: Boolean,
        ownNumbers: OwnNumbers,
    ): StoreAnswer<Int> {
        val projected = now()
        val answer = projected.setRead(messages, read, ownNumbers)
        if (answer is StoreAnswer.Rows && !phone.tables.refuses) {
            messages.forEach { handle ->
                val table = if (handle.ref.kind == MessageKind.SMS) "sms" else "pdu"
                phone.tables.change("UPDATE $table SET read=${if (read) 1 else 0} WHERE _id=${handle.ref.id}")
            }
        }
        return answer
    }

    override fun changes() = emptyFlow<Unit>()
}
