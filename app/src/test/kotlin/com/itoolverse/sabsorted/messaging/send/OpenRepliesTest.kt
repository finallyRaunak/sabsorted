package com.itoolverse.sabsorted.messaging.send

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

private const val KEPT_MS = 7 * 86_400_000L

class OpenRepliesTest {
    private val world = SendWorld()
    private val open = world.openReplies()
    private val file get() = world.folderRoot.resolve("open_replies")

    @After
    fun close() {
        file.setReadable(true)
        world.close()
    }

    private fun reply(text: String) = OpenReply(world.now++, "SMS:1:1000", 7, "+910000000001", text)

    private fun texts(of: OpenReplies = open) = of.all().map { it.text }

    @Test
    fun everyOpenAnswerIsHeldAndOneIsTakenOutByItself() {
        val first = reply("made-up first")
        open.add(first)
        open.add(reply("made-up second"))

        assertEquals(listOf("made-up first", "made-up second"), texts(world.openReplies()))
        open.remove(first.dateMs)
        assertEquals(listOf("made-up second"), texts(world.openReplies()))
    }

    @Test
    fun aFileThatCannotBeReadIsNotWrittenOverAndTheNewAnswerWaits() {
        open.add(reply("made-up first"))
        val before = file.readBytes().toList()
        file.setReadable(false)

        open.add(reply("made-up second"))

        assertEquals(listOf("made-up second"), texts())
        file.setReadable(true)
        assertEquals(before, file.readBytes().toList())
        assertEquals(listOf("made-up first", "made-up second"), texts())
        assertEquals(listOf("made-up first", "made-up second"), texts(world.openReplies()))
    }

    @Test
    fun anAnswerThatCouldNotBeWrittenIsWrittenLater() {
        world.failsFiles = true
        open.add(reply("made-up first"))
        world.failsFiles = false

        open.add(reply("made-up second"))

        assertEquals(listOf("made-up first", "made-up second"), texts(world.openReplies()))
    }

    @Test
    fun anAnswerTakenOutBeforeItCouldBeWrittenNeverIs() {
        val first = reply("made-up first")
        world.failsFiles = true
        open.add(first)
        open.remove(first.dateMs)
        world.failsFiles = false

        assertEquals(emptyList<String>(), texts())
        assertEquals(emptyList<String>(), texts(world.openReplies()))
    }

    // It is not dropped here: the person is told of it first.
    @Test
    fun anAnswerOverAWeekOldIsStillGivenAndSaysSo() {
        val old = reply("made-up first")
        open.add(old)
        assertEquals(false, open.isOld(old))
        world.now += KEPT_MS + 1

        assertEquals(listOf("made-up first"), texts(world.openReplies()))
        assertEquals(true, open.isOld(old))
    }
}
