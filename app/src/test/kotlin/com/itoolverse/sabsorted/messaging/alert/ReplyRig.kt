package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.ReplyNotices
import com.itoolverse.sabsorted.messaging.send.ReplySends
import com.itoolverse.sabsorted.messaging.send.SendWorld
import kotlinx.coroutines.runBlocking

internal const val ASKED_BY = "+910000000001"
internal const val ANSWERED = "made-up answer"
internal const val CAME_MS = 1_000L

private val IN_DOUBT = listOf(SendState.SENDING, SendState.UNKNOWN)

internal enum class Said { CHOOSE_SIM, UNSENT, LOST }

/** One phone with received messages, and the process that answers them from their alerts. */
internal class ReplyRig : AutoCloseable {
    val world = SendWorld()
    val incoming = FakeMessageStore()
    var hasRole = true
    var privacy = AlertPrivacy()
    var isReduced = false

    val said = mutableListOf<Said>()
    val sureness = mutableListOf<Boolean>()
    var failsNotices = false
    val dismissed = mutableListOf<String>()
    val refreshed = mutableListOf<String>()

    /** Put in place of the notices that only take notes. Asked for each new process. */
    var noticesOf: (() -> ReplyNotices)? = null

    /** The drafts cannot say whether they took an answer. */
    var draftsAreSilent = false

    /** Put in place of the sender's replies. */
    var replies: ((ReplySends) -> ReplySends)? = null

    var action = newAction()
        private set

    private fun newAction() =
        ReplyAction(
            replies = replies?.invoke(world.sender.replies) ?: world.sender.replies,
            messages = incoming,
            sims = world.radio::sims,
            simFor = world.sender::simFor,
            keys = world.draftKeys,
            taken = world.journal("quick_replies"),
            open = world.openReplies(),
            keepDraft = world.sender.drafts::appendFromOutside,
            isHandedIn = { chatKey, handIn ->
                check(!draftsAreSilent) { "made-up" }
                world.sender.drafts.hasTaken(chatKey, handIn)
            },
            notices = noticesOf?.invoke() ?: taken(),
            read =
                ReadAction(
                    incoming,
                    object : SmsAccess {
                        override fun isReady() = hasRole
                    },
                ),
            settling = AlertSettling({ tag, _ -> dismissed += tag }, {}, {}, {}),
            refresh = { refreshed += it },
            privacy = { privacy },
            isReduced = { isReduced },
        )

    private fun taken(): ReplyNotices =
        object : ReplyNotices {
            override suspend fun chooseSim(
                chatKey: String,
                sendId: Long?,
            ) = tell(Said.CHOOSE_SIM)

            override suspend fun unsent(
                chatKey: String?,
                sendId: Long?,
                isSure: Boolean,
            ) = tell(Said.UNSENT).also { sureness += isSure }

            override fun lost(chatKey: String?) = tell(Said.LOST)

            private fun tell(what: Said) {
                check(!failsNotices) { "made-up" }
                world.point()
                said += what
                world.point()
            }
        }

    /** The process ends and another starts. */
    fun restart() {
        world.restart()
        action = newAction()
    }

    fun renew() {
        action = newAction()
    }

    /** The key of the notes, so that making it is not the first write of a test. */
    fun makeKey() {
        world.journal("quick_replies").stampOf("")
    }

    fun add(
        id: Long = 1,
        sender: String = ASKED_BY,
        date: Long = CAME_MS,
    ) = incoming.add(storedSms(id = id, address = sender, dateMs = date, subId = 1))

    fun addGroup(id: Long = 1): MessageRef =
        incoming.add(
            storedMms(
                id = id,
                parties =
                    listOf(
                        Party(PartyRole.FROM, ASKED_BY),
                        Party(PartyRole.TO, "+910000000002"),
                        Party(PartyRole.TO, "+910000000003"),
                    ),
                dateMs = CAME_MS,
                box = MessageBox.INBOX,
            ),
        )

    @Suppress("LongParameterList") // One for each thing a test varies in the intent.
    fun want(
        text: String? = ANSWERED,
        tag: String = "SMS:1:$CAME_MS",
        heard: Long = 7,
        subId: Int? = 1,
        chat: String? = ASKED_BY,
        isSimShown: Boolean = false,
    ) = alertWant(
        TapKind.REPLY.name,
        mapOf(
            EXTRA_TAG to tag,
            EXTRA_HEARD to heard,
            EXTRA_SUB to subId,
            EXTRA_SIM_SHOWN to isSimShown,
            EXTRA_CHAT to chat,
        )::get,
    ) { text }!!

    fun reply(want: AlertWant = want()) = runBlocking { action.reply(want) }

    fun recover() = runBlocking { action.recover() }

    fun addresses() = world.radio.handOvers.map { it.address }

    fun isRead(
        id: Long = 1,
        kind: MessageKind = MessageKind.SMS,
    ) = runBlocking {
        (incoming.read(listOf(MessageRef(kind, id))) as StoreAnswer.Rows).value.single().isRead
    }

    /** It was about to be handed over when the process ended: the chat says it is not sure, and no alert does. */
    fun isInDoubt(text: String = ANSWERED): Boolean {
        val sends = world.sends().filter { it.body == text }
        return sends.isNotEmpty() && sends.all { it.state in IN_DOUBT }
    }

    /** The answer is in the store, in a send, or in a draft. */
    fun isKept(text: String = ANSWERED) =
        world.store.rows.values
            .any { it.body == text } ||
            world.sends().any { it.body == text } ||
            runBlocking { world.dao.drafts().any { text in it.body } }

    override fun close() = world.close()
}
