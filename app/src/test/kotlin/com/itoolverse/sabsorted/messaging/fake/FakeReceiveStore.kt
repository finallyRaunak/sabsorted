package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.AndroidReceiveStore
import com.itoolverse.sabsorted.data.store.FoundRow
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.UnseenRow

/**
 * The app's own [ReceiveStore] over the made-up tables of [android], where a test adds, changes and reads rows.
 * Without the role nothing is read or written, and Android refuses an insert.
 */
class FakeReceiveStore(
    val android: FakeReceiveTables = FakeReceiveTables(),
) : ReceiveStore {
    /** The SMS role and the permission. */
    var ready = true

    /** Android takes no write. */
    var refuses by android::refuses

    /** How many of the next calls throw, which the real store never does: for a caller that must go on. */
    var throwNext = 0

    /** Called with the method's name before it answers: to take access away between two calls, or to end there. */
    var onCall: (String) -> Unit = {}

    private val store =
        AndroidReceiveStore(
            object : SmsAccess {
                override fun isReady() = ready
            },
            android.tables,
        )

    private fun <T> call(
        name: String,
        work: () -> T,
    ): T {
        onCall(name)
        if (throwNext > 0) {
            throwNext--
            error("made-up failure")
        }
        return work()
    }

    override fun setSeen(
        ref: MessageRef,
        dateMs: Long,
        seen: Boolean,
    ): Boolean = call("setSeen") { store.setSeen(ref, dateMs, seen) }

    override fun isSeen(
        ref: MessageRef,
        dateMs: Long,
    ): Boolean? = call("isSeenAt") { store.isSeen(ref, dateMs) }

    override fun insert(sms: NewSms): Long = call("insert") { if (ready) store.insert(sms) else 0 }

    override fun findSms(
        sms: NewSms,
        sinceMs: Long,
    ): StoreAnswer<List<FoundRow>> = call("findSms") { store.findSms(sms, sinceMs) }

    override fun findSmsAnyText(
        sms: NewSms,
        sinceMs: Long,
    ): StoreAnswer<List<FoundRow>> = call("findSmsAnyText") { store.findSmsAnyText(sms, sinceMs) }

    override fun isRepeat(
        ref: MessageRef,
        sms: NewSms,
    ): Boolean = call("isRepeat") { store.isRepeat(ref, sms) }

    override fun unseen(
        kind: MessageKind,
        sinceMs: Long,
        aboveId: Long?,
    ): StoreAnswer<List<UnseenRow>> = call("unseen") { store.unseen(kind, sinceMs, aboveId) }

    override fun creatorOf(ref: MessageRef): String? = call("creatorOf") { store.creatorOf(ref) }

    /** `seen` of a row, as the store holds it. */
    fun isSeen(ref: MessageRef): Boolean = android.number(ref.kind, ref.id, "seen") == 1L

    fun remove(ref: MessageRef) = android.remove(ref.kind, ref.id)

    fun smsRef(id: Long) = MessageRef(MessageKind.SMS, id)
}
