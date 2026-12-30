package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer

/** The rows of [sent] as [MessageStore.read] gives them. Nothing else of the store is answered from them. */
class SentRowsStore(
    private val sent: FakeSendStore,
) : MessageStore by FakeMessageStore() {
    override suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> {
        if (!sent.hasAccess) return StoreAnswer.NoAccess
        val found =
            refs.filter { it.kind == MessageKind.SMS }.mapNotNull { ref ->
                sent.rows[ref.id]?.let { row ->
                    StoredMessage(
                        ref = ref,
                        box = row.box,
                        parties = listOf(Party(PartyRole.TO, row.address)),
                        body = row.body,
                        dateMs = row.dateMs,
                        dateSentMs = null,
                        isRead = true,
                        subId = row.subId,
                        threadId = null,
                    )
                }
            }
        return StoreAnswer.Rows(found)
    }
}
