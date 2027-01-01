package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.send.Looked
import com.itoolverse.sabsorted.messaging.send.ReplySends
import com.itoolverse.sabsorted.messaging.send.ReplyStamp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

private const val SECOND = "made-up second"

// The start of a process keeps what an ended one left, while the same intents may be given again.
class ReplyClaimTest {
    private val rig = ReplyRig()
    private val gate = CompletableDeferred<Unit>()

    @After
    fun close() = rig.close()

    private fun second() = rig.want(SECOND, tag = "SMS:2:$CAME_MS")

    /** Each of [wants] is left open by a process that ends. In the next one the first look at a record waits. */
    private fun leftBehind(vararg wants: AlertWant) {
        runBlocking {
            rig.world.lock.lock()
            wants
                .map { launch(start = CoroutineStart.UNDISPATCHED) { rig.action.reply(it) } }
                .forEach { it.cancel() }
            rig.world.lock.unlock()
        }
        rig.restart()
        var isFirst = true
        rig.replies = { real ->
            object : ReplySends by real {
                override suspend fun look(stamp: ReplyStamp): Looked {
                    if (isFirst) {
                        isFirst = false
                        gate.await()
                    }
                    return real.look(stamp)
                }
            }
        }
        rig.renew()
    }

    /** [want] is given again while the start is busy with the first of what was left. */
    private fun givenAgainDuringRecover(
        want: AlertWant,
        then: () -> Unit = {},
    ) = runBlocking {
        launch(start = CoroutineStart.UNDISPATCHED) { rig.action.recover() }
        launch(start = CoroutineStart.UNDISPATCHED) { rig.action.reply(want) }
        then()
        gate.complete(Unit)
    }

    @Test
    fun aLeftAnswerThatAReplyTookUpIsNotAlsoKeptByTheStart() {
        rig.add()
        rig.add(id = 2)
        leftBehind(rig.want(), second())

        givenAgainDuringRecover(second())

        assertEquals(1, rig.world.radio.handOvers.size)
        assertEquals(listOf(Said.UNSENT), rig.said)
        assertEquals(
            listOf(ANSWERED),
            rig.world
                .sends()
                .filter { it.handedAt == null }
                .map { it.body },
        )
    }

    @Test
    fun aReplyForTheAnswerTheStartIsOnIsANewOneWithItsOwnDate() {
        rig.add()
        leftBehind(rig.want())
        var open = 0

        givenAgainDuringRecover(rig.want()) {
            open =
                rig.world
                    .openReplies()
                    .all()
                    .size
        }

        // Its own note is on disk before it waits for its turn.
        assertEquals(2, open)
        assertEquals(1, rig.world.radio.handOvers.size)
        assertEquals(
            2,
            rig.world
                .sends()
                .map { it.messageDateMs }
                .distinct()
                .size,
        )
    }
}
