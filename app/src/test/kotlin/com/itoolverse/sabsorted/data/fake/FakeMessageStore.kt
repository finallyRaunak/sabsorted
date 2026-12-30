package com.itoolverse.sabsorted.data.fake

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePage
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.data.store.StubPage
import com.itoolverse.sabsorted.parser.fixtures.MadeUpSms
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

private val NEWEST_FIRST =
    compareByDescending<StoredMessage> { it.dateMs }.thenByDescending { it.ref.id }.thenBy { it.ref.kind }

/** A store in memory. New ids are the highest plus one, as in the SMS table, so a removed id comes back. */
class FakeMessageStore : MessageStore {
    private val messages = LinkedHashMap<MessageRef, StoredMessage>()
    private val changed =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    var ready = true

    /** How many of the next calls fail. */
    var failNext = 0

    /** Called with the method's name before it answers, to change the store or to end the caller there. */
    var onCall: (String) -> Unit = {}

    /** Runs after whole messages were read by their refs and before they are handed over. */
    var afterRead: suspend () -> Unit = {}

    /** Runs between reading what is to be marked read and marking it. */
    var beforeMarking: () -> Unit = {}

    var maxPageAsked = 0
        private set

    /** How many whole messages were asked for by their refs. */
    var messagesRead = 0

    /** How many messages were asked for without their text. */
    var partiesRead = 0

    /** Messages whose parties are left out of an answer, as when they cannot be read. */
    var withoutParties = emptySet<MessageRef>()

    fun add(message: StoredMessage): MessageRef {
        require(message.ref !in messages) { "A message with this ref is there already" }
        put(message.ref, message)
        return message.ref
    }

    /** A received SMS under the next free id. */
    fun add(sms: MadeUpSms): MessageRef =
        add(
            storedSms(
                id = highestId(MessageKind.SMS) + 1,
                address = sms.sender,
                body = sms.body,
                dateMs = sms.receivedAtMillis,
                subId = sms.simSlot,
            ),
        )

    fun clear() = messages.clear()

    fun remove(ref: MessageRef) {
        if (messages.remove(ref) != null) changed.tryEmit(Unit)
    }

    /** Puts [message] under [ref], as when another message has been given the same id. */
    fun replace(
        ref: MessageRef,
        message: StoredMessage,
    ) = put(ref, message.copy(ref = ref))

    /** As [replace], with nothing announced yet. */
    fun replaceUnannounced(
        ref: MessageRef,
        message: StoredMessage,
    ) {
        messages[ref] = message.copy(ref = ref)
    }

    override suspend fun newestFirst(
        after: StorePosition,
        limit: Int,
    ): StoreAnswer<StorePage> = page("newestFirst", after, limit)

    private fun page(
        method: String,
        after: StorePosition,
        limit: Int,
    ): StoreAnswer<StorePage> {
        maxPageAsked = maxOf(maxPageAsked, limit)
        return answer(method) {
            val left = messages.values.filter { isAfter(it, after) }.sortedWith(NEWEST_FIRST)
            val page = left.take(limit)

            fun last(
                kind: MessageKind,
                before: StorePosition.At?,
            ) = page.lastOrNull { it.ref.kind == kind }?.let { StorePosition.At(it.dateMs, it.ref.id) } ?: before
            val next = StorePosition(last(MessageKind.SMS, after.sms), last(MessageKind.MMS, after.mms))
            StorePage(page, next, isLast = left.size <= limit)
        }
    }

    override suspend fun newestStubs(
        after: StorePosition,
        limit: Int,
    ): StoreAnswer<StubPage> =
        when (val page = page("newestStubs", after, limit)) {
            is StoreAnswer.Rows -> {
                StoreAnswer.Rows(StubPage(page.value.messages.map(::stubOf), page.value.next, page.value.isLast))
            }

            StoreAnswer.NoAccess -> {
                StoreAnswer.NoAccess
            }

            StoreAnswer.Failed -> {
                StoreAnswer.Failed
            }
        }

    override suspend fun sentLater(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): StoreAnswer<List<MessageStub>> {
        maxPageAsked = maxOf(maxPageAsked, limit)
        return answer("sentLater") {
            messages.values
                .filter { it.ref.kind == kind && it.ref.id > afterId }
                .filter { listDateOf(it.dateMs, it.dateSentMs) != it.dateMs }
                .sortedBy { it.ref.id }
                .take(limit)
                .map(::stubOf)
        }
    }

    override suspend fun readAt(
        kind: MessageKind,
        dateMs: Long,
    ): StoreAnswer<List<StoredMessage>> =
        answer("readAt") { messages.values.filter { it.ref.kind == kind && it.dateMs == dateMs } }

    override suspend fun readInSecond(
        kind: MessageKind,
        secondMs: Long,
    ): StoreAnswer<List<StoredMessage>> =
        answer("readInSecond") {
            messages.values.filter { it.ref.kind == kind && it.dateMs in secondMs..secondMs + 999 }
        }

    override suspend fun stubs(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): StoreAnswer<List<MessageStub>> {
        maxPageAsked = maxOf(maxPageAsked, limit)
        return answer("stubs") {
            messages.values
                .filter { it.ref.kind == kind && it.ref.id > afterId }
                .sortedBy { it.ref.id }
                .take(limit)
                .map(::stubOf)
        }
    }

    override suspend fun stubsAt(refs: Collection<MessageRef>): StoreAnswer<List<MessageStub>> =
        answer("stubsAt") { refs.distinct().mapNotNull(messages::get).map(::stubOf) }

    override suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> =
        answer("read") { refs.distinct().mapNotNull(messages::get).also { messagesRead += it.size } }
            .also { afterRead() }

    override suspend fun readParties(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> =
        answer("readParties") {
            refs
                .distinct()
                .mapNotNull(messages::get)
                .also { partiesRead += it.size }
                .filterNot { it.ref in withoutParties }
                .map(::withoutText)
        }

    override suspend fun highestIds(): StoreAnswer<HighestIds> =
        answer("highestIds") { HighestIds(highestId(MessageKind.SMS), highestId(MessageKind.MMS)) }

    override suspend fun count(): StoreAnswer<Int> = answer("count") { messages.size }

    override suspend fun writtenTo(): StoreAnswer<Set<String>> =
        answer("writtenTo") {
            messages.values
                .filterNot { it.box.isIncoming || it.box == MessageBox.DRAFT }
                .flatMap { message -> message.parties.filter { it.role != PartyRole.FROM } }
                .mapTo(mutableSetOf()) { it.address }
        }

    override fun insertIncoming(sms: NewSms): Long {
        val rows = answer("insertIncoming") { highestId(MessageKind.SMS) + 1 } as? StoreAnswer.Rows ?: return 0
        add(
            storedSms(
                id = rows.value,
                address = sms.sender,
                body = sms.body,
                dateMs = sms.arrivedAtMs,
                dateSentMs = sms.sentAtMs,
                subId = sms.subId,
            ),
        )
        return rows.value
    }

    override suspend fun setRead(
        messages: Collection<MessageHandle>,
        read: Boolean,
        ownNumbers: OwnNumbers,
    ): StoreAnswer<Int> =
        answer("setRead") {
            val shown =
                messages.mapNotNull { handle ->
                    this.messages[handle.ref]?.takeIf {
                        it.isRead != read && isPrintOf(handle.exactPrint, it, ownNumbers)
                    }
                }
            beforeMarking()
            // As the real store: only where the row still holds what was just read.
            val still = shown.distinctBy { it.ref }.filter { this.messages[it.ref]?.holdsWhat(it) == true }
            still.forEach { put(it.ref, checkNotNull(this.messages[it.ref]).copy(isRead = read)) }
            still.size
        }

    // The columns of the store that stand in the condition of the update.
    private fun StoredMessage.holdsWhat(seen: StoredMessage) =
        dateMs == seen.dateMs &&
            (
                ref.kind == MessageKind.MMS ||
                    (body == seen.body && parties.map { it.address } == seen.parties.map { it.address })
            )

    override fun changes(): Flow<Unit> {
        onCall("changes")
        return changed
    }

    private fun withoutText(message: StoredMessage) =
        with(message) { StoredMessage(ref, box, parties, "", dateMs, dateSentMs, isRead, subId, threadId) }

    private fun stubOf(message: StoredMessage) =
        MessageStub(
            message.ref,
            message.dateMs,
            message.box,
            message.isRead,
            message.threadId,
            partyMarkOf(message.parties).takeIf { message.ref.kind == MessageKind.SMS },
            message.dateSentMs,
        )

    private fun <T> answer(
        method: String,
        value: () -> T,
    ): StoreAnswer<T> {
        onCall(method)
        return when {
            !ready -> StoreAnswer.NoAccess
            failNext > 0 -> StoreAnswer.Failed.also { failNext-- }
            else -> StoreAnswer.Rows(value())
        }
    }

    private fun put(
        ref: MessageRef,
        message: StoredMessage,
    ) {
        messages[ref] = message
        changed.tryEmit(Unit)
    }

    private fun highestId(kind: MessageKind): Long = messages.keys.filter { it.kind == kind }.maxOfOrNull { it.id } ?: 0

    private fun isAfter(
        message: StoredMessage,
        after: StorePosition,
    ): Boolean {
        val at = (if (message.ref.kind == MessageKind.SMS) after.sms else after.mms) ?: return true
        return message.dateMs < at.dateMs || (message.dateMs == at.dateMs && message.ref.id < at.id)
    }
}
