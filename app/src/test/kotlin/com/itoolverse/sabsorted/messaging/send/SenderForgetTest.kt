package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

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
    fun `a database that gives no answer is told, and nothing changes`() {
        val send = failed()
        world.failNextDatabaseCall()

        assertEquals(Forgotten.FAILED, forget(refOf(send), send.exactPrint))

        assertEquals(listOf(SendState.FAILED), world.states())
    }
}
