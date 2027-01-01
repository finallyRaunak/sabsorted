package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

private const val RESPOND_VIA_MESSAGE = "android.intent.action.RESPOND_VIA_MESSAGE"
private const val CALLER = "+910000000001"
private const val INDEX_EXTRA = "android.telephony.extra.SUBSCRIPTION_INDEX"
private const val TEXT_EXTRA = "android.intent.extra.TEXT"

/** The ways a call screen names a SIM, and those of them that cannot be told. */
class QuickReplySimNameTest {
    private val world = SendWorld()
    private val quick = world.newQuickReply()

    @After
    fun close() = world.close()

    private fun call(vararg extras: Pair<String, Any?> = arrayOf(TEXT_EXTRA to TEXT)) =
        replyCall(
            OutsideIntent(RESPOND_VIA_MESSAGE, "smsto:$CALLER", mapOf(*extras)::get) { null },
            isAgain = false,
            cameMs = world.radio.elapsed,
        )

    private fun deliver(call: ReplyCall = call()) = runBlocking { quick.handle(call) {} }

    private fun named(subId: Any?) = call(TEXT_EXTRA to TEXT, INDEX_EXTRA to subId)

    private fun oneSim() = world.radio.takeOut(2)

    private fun sims() = world.radio.handOvers.map { it.subId }

    private fun assertKept() {
        assertEquals(listOf(SendState.FAILED), world.states())
        assertEquals(emptyList<Int>(), sims())
    }

    @Test
    fun aLongNamesASimAsAnIntDoes() {
        deliver(named(2L))

        assertEquals(listOf(2), sims())
    }

    @Test
    fun aLongNameOfASimThatIsGoneIsNotReplacedByTheOnlyOneLeft() {
        oneSim()

        deliver(named(2L))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    // It names a SIM, and which one cannot be told: not the same as naming none.
    @Test
    fun aNameThatIsNoSimIdAsks() {
        oneSim()
        val names = listOf<Any>("2", 2.0, true, Int.MAX_VALUE + 1L, 4_294_967_297L, Long.MIN_VALUE)

        names.forEach {
            deliver(named(it))
            world.radio.elapsed += 60_000
        }

        assertEquals(emptyList<Int>(), sims())
        assertEquals(List(names.size) { SendState.FAILED }, world.states())
        assertEquals(List(names.size) { Told.CHOOSE_SIM }, world.told)
    }

    @Test
    fun aNameThatCannotBeReadAsks() {
        oneSim()
        val intent =
            OutsideIntent(RESPOND_VIA_MESSAGE, "smsto:$CALLER", { name ->
                if (name == INDEX_EXTRA) error("made-up unreadable parcel")
                TEXT.takeIf { name == TEXT_EXTRA }
            }) { null }

        deliver(replyCall(intent, isAgain = false, cameMs = 0))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    @Test
    fun anIntAndALongThatDifferAsk() {
        oneSim()

        deliver(call(TEXT_EXTRA to TEXT, INDEX_EXTRA to 1L, "subscription" to 2))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    @Test
    fun aUsableNameBesideOneThatIsNotAsks() {
        oneSim()

        deliver(call(TEXT_EXTRA to TEXT, INDEX_EXTRA to 1, "subscription" to "1"))

        assertKept()
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }

    // The same words with no SIM named have just gone: this one is still kept and asked about.
    @Test
    fun anUnclearNameRightAfterASentReplyIsNotDroppedAsGivenTwice() {
        oneSim()
        deliver()

        deliver(named("2"))

        assertEquals(1, sims().size)
        assertEquals(listOf(Told.CHOOSE_SIM), world.told)
    }
}
