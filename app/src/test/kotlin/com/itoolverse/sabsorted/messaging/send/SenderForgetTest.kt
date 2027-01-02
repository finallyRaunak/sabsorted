package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

private const val OTHER = "+910000000002"
private const val THIRD = "+910000000003"
private const val GENERIC_FAILURE = 1

class SenderForgetTest {
    private val world = SendWorld()

    @After
    fun close() = world.close()

    private fun reply() = runBlocking { world.sender.reply(Reply(CHAT, listOf(CHAT), TEXT, 1)) }

    private fun failed(): SendRow {
        world.store.refused += StoreCall.SET_BOX
        reply()
        world.store.refused.clear()
        return world.sends().single()
    }

    private fun refOf(send: SendRow) = MessageRef(MessageKind.SMS, checkNotNull(send.providerId))

    private fun forget(
        ref: MessageRef,
        print: String,
    ) = runBlocking { world.sender.forget(ref, print) }

    @Test
    fun `a failed send leaves no record, part or retry, and no row after the next start`() {
        val send = failed()

        assertEquals(Forgotten.FORGOTTEN, forget(refOf(send), send.exactPrint))

        assertEquals(emptyList<SendRow>(), world.sends())
        assertEquals(emptyList<Any>(), runBlocking { world.dao.parts(send.id) })
        assertNull(runBlocking { world.dao.operation(send.operationId) })
        assertFalse(runBlocking { world.sender.retry(send.id, null, send.attempt) })
        world.store.rows.clear()
        world.restart()
        runBlocking { world.sender.recover() }
        assertEquals(emptyMap<Long, Any>(), world.store.rows)
    }

    @Test
    fun `one whose row was never recorded is ended too, so that no start writes it again`() {
        val send = failed()
        runBlocking { world.dao.clearRow(send.id) }

        assertEquals(Forgotten.FORGOTTEN, forget(refOf(send), send.exactPrint))

        assertEquals(emptyList<SendRow>(), world.sends())
    }

    @Test
    fun `one that is being sent is left as it is`() {
        reply()
        val send = world.sends().single()

        assertEquals(Forgotten.SENDING, forget(refOf(send), send.exactPrint))

        assertEquals(listOf(SendState.SENDING), world.states())
    }

    @Test
    fun `another message at the same id changes nothing`() {
        val send = failed()

        assertEquals(Forgotten.NONE, forget(refOf(send), "another print"))

        assertEquals(listOf(SendState.FAILED), world.states())
    }

    @Test
    fun `a message that was never sent from here has nothing to forget`() {
        assertEquals(Forgotten.NONE, forget(MessageRef(MessageKind.SMS, 9), "a print"))
    }

    @Test
    fun `an sms send is never taken for a picture message at the same number`() {
        val send = failed()

        val named =
            runBlocking { world.dao.sendsNaming(MessageKind.MMS, checkNotNull(send.providerId), send.exactPrint) }

        assertEquals(emptyList<SendRow>(), named)
    }

    @Test
    fun `another message at a reused id, known by its own print, keeps the send`() {
        val send = failed()
        val id = checkNotNull(send.providerId)
        val other = OutgoingSms(CHAT, "another made-up text", send.messageDateMs + 5_000, 1)
        world.store.rows.remove(id)
        assertEquals(id, world.store.put(other, MessageBox.FAILED))
        val there =
            storedSms(id, CHAT, other.body, other.dateMs, MessageBox.FAILED)

        assertEquals(Forgotten.NONE, forget(there.ref, printsOf(there, OwnNumbers()).exact))

        assertEquals(listOf(SendState.FAILED), world.states())
    }

    @Test
    fun `forgetting one person's failed send sets the state of the group's operation anew`() {
        runBlocking { world.sender.reply(Reply(CHAT, listOf(CHAT, OTHER), TEXT, 1)) }
        world.answer(0, RESULT_ACCEPTED)
        world.answer(1, GENERIC_FAILURE)
        val failed = world.sends().single { it.state == SendState.FAILED }

        assertEquals(Forgotten.FORGOTTEN, forget(refOf(failed), failed.exactPrint))

        assertEquals(listOf(OperationState.DONE), world.operationStates())
    }

    @Suppress("LongParameterList") // Every value a test varies, with defaults.
    private fun pictureSend(
        state: SendState,
        providerId: Long?,
        print: String,
        recipient: String = CHAT,
        dateMs: Long = MADE_UP_TIME,
        id: Long = 1,
        body: String? = null,
    ) = runBlocking {
        world.dao.insertOperation(OperationRow(id, OperationType.SEND, OperationState.FAILED, "made up", 0, 0))
        world.dao.insertSend(
            SendRow(
                id = id,
                operationId = id,
                chatKey = CHAT,
                recipient = recipient,
                kind = MessageKind.MMS,
                providerId = providerId,
                fingerprint = "made up",
                exactPrint = print,
                body = body,
                messageDateMs = dateMs,
                simSlot = null,
                simSubId = null,
                state = state,
            ),
        )
    }

    @Test
    fun `the files of a picture message that is back in the draft stay`() {
        val deleted = mutableListOf<Long>()
        world.deleteFiles = { deleted += it.id }
        pictureSend(SendState.DRAFT, providerId = 7, print = "a print")

        assertEquals(Forgotten.FORGOTTEN, forget(MessageRef(MessageKind.MMS, 7), "a print"))

        assertEquals(emptyList<Long>(), deleted)
    }

    // The store has its row, made while the send's print differs: this phone was not yet known to be among them.
    private fun stored(): StoredMessage {
        val message =
            storedMms(
                id = 7,
                parties = listOf(Party(PartyRole.TO, CHAT), Party(PartyRole.TO, OTHER)),
                box = MessageBox.FAILED,
            )
        world.pictureMessages =
            object : MessageStore by FakeMessageStore() {
                override suspend fun read(refs: Collection<MessageRef>) = StoreAnswer.Rows(listOf(message))
            }
        world.ownNumbers = OwnNumbers(listOf(OTHER))
        return message
    }

    @Test
    fun `a picture send with no row recorded and another print is ended by date, people and words`() {
        val message = stored()
        val words = message.parts.single().text
        pictureSend(SendState.FAILED, null, "with this phone", recipient = "$CHAT\n$OTHER", body = words)

        val result = forget(message.ref, printsOf(message, world.ownNumbers).exact)

        assertEquals(Forgotten.FORGOTTEN, result)
        assertEquals(emptyList<SendRow>(), world.sends())
    }

    @Test
    fun `one with no row recorded and other words, to the same people in the same second, stays`() {
        val message = stored()
        pictureSend(SendState.FAILED, null, "x", recipient = "$CHAT\n$OTHER", body = "other made-up words")

        val result = forget(message.ref, printsOf(message, world.ownNumbers).exact)

        assertEquals(Forgotten.NONE, result)
        assertEquals(1, world.sends().size)
    }

    @Test
    fun `one with no row recorded to other people, or of another second, stays`() {
        val message = stored()
        pictureSend(SendState.FAILED, providerId = null, print = "x", recipient = THIRD, id = 1)
        pictureSend(SendState.FAILED, providerId = null, print = "y", dateMs = MADE_UP_TIME + 1_000, id = 2)

        val result = forget(message.ref, printsOf(message, world.ownNumbers).exact)

        assertEquals(Forgotten.NONE, result)
        assertEquals(2, world.sends().size)
    }

    @Test
    fun `a database that gives no answer is told, and nothing changes`() {
        val send = failed()
        world.failNextDatabaseCall()

        assertEquals(Forgotten.FAILED, forget(refOf(send), send.exactPrint))

        assertEquals(listOf(SendState.FAILED), world.states())
    }
}
