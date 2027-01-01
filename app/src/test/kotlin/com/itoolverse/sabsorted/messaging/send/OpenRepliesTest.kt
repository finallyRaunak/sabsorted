package com.itoolverse.sabsorted.messaging.send

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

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

    private fun reply(text: String) =
        OpenReply(ReplyStamp(world.now, world.now++), "SMS:1:1000", 7, "+910000000001", text)

    private fun texts(of: OpenReplies = open) = of.all().map { it.text }

    @Test
    fun everyOpenAnswerIsHeldAndOneIsTakenOutByItself() {
        val first = reply("made-up first")
        open.add(first)
        open.add(reply("made-up second"))

        assertEquals(listOf("made-up first", "made-up second"), texts(world.openReplies()))
        open.remove(first.stamp.id)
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
        open.remove(first.stamp.id)
        world.failsFiles = false

        assertEquals(emptyList<String>(), texts())
        assertEquals(emptyList<String>(), texts(world.openReplies()))
    }

    @Test
    fun twoOfTheSameDateAreTakenOutOneByOne() {
        val first = OpenReply(ReplyStamp(world.now, 1), "SMS:1:1000", 7, null, "made-up first")
        open.add(first)
        open.add(OpenReply(ReplyStamp(world.now, 2), "SMS:2:1000", 7, null, "made-up second"))

        open.remove(first.stamp.id)

        assertEquals(listOf("made-up second"), texts(world.openReplies()))
    }

    // Written before an answer had an id: still read, with an id that no send has and that stays the same.
    @Test
    fun anEntryWithoutAnIdKeepsItsTextAndStaysApart() {
        val now = world.now
        file.writeText(
            listOf("made-up first", "made-up second").joinToString("") {
                "$now 7 ${coded("SMS:1:1000")} - ${coded(it)}\n"
            },
        )

        val read = world.openReplies().all()

        assertEquals(listOf("made-up first", "made-up second"), read.map { it.text })
        assertEquals(listOf(now, now), read.map { it.stamp.dateMs })
        assertTrue(read.all { it.stamp.id < 0 })
        assertEquals(read.map { it.stamp }, world.openReplies().all().map { it.stamp })
        open.remove(read.first().stamp.id)
        assertEquals(listOf("made-up second"), texts(world.openReplies()))
    }

    @Test
    fun anEntryWhoseIdIsDamagedKeepsItsText() {
        val ids = listOf("x", "", "99999999999999999999")
        file.writeText(
            ids.joinToString("") { "${world.now} 7 ${coded("SMS:1:1000")} - ${coded("made-up $it")} $it\n" },
        )

        val read = world.openReplies().all()

        assertEquals(ids.map { "made-up $it" }, read.map { it.text })
        assertTrue(read.all { it.stamp.id < 0 })
    }

    private fun coded(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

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
