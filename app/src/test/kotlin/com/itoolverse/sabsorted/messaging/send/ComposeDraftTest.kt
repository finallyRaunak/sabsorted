package com.itoolverse.sabsorted.messaging.send

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a request of another app does to the draft of its chat. */
class ComposeDraftTest {
    private val world = SendWorld()
    private val request =
        composeRequest(
            OutsideIntent("android.intent.action.SENDTO", "smsto:$CHAT?body=shared", { null }, { null }),
            "com.example.own",
        )

    @After
    fun close() = world.close()

    private fun open(name: String) =
        runBlocking {
            world.sender.drafts.appendFromOutside(CHAT, request.recipients, request.body, name)
        }

    @Test
    fun theTextGoesAfterTheDraftThatIsThereAndSendsNothing() {
        world.draft("kept")

        assertTrue(open("one"))

        assertEquals("kept\nshared", world.draftText())
        assertTrue(world.radio.handOvers.isEmpty())
        assertTrue(world.store.rows.isEmpty())
    }

    @Test
    fun theSameRequestOpenedAgainAddsNothing() {
        world.draft("kept")
        open("one")

        open("one")
        world.restart()
        open("one")

        assertEquals("kept\nshared", world.draftText())
    }

    @Test
    fun theSameRequestOpenedAgainAfterItsTextWasSentBringsNothingBack() {
        open("one")
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }
        world.restart()

        open("one")

        assertNull(world.draftText())
    }
}
