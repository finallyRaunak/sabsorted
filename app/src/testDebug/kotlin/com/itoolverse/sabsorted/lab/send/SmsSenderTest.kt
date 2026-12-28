// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import com.itoolverse.sabsorted.lab.LabStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val TEXT = "made-up text of 25 chars."
private const val OK = RESULT_ACCEPTED
private const val TEN_MINUTES = 600_000L

class SmsSenderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var bench: SendBench
    private val platform get() = bench.platform
    private val sender get() = bench.sender

    @Before
    fun setUp() {
        bench = SendBench(folder.root)
    }

    private fun prepared(text: String = TEXT): Long {
        bench.store.edit { drafts[NUMBER] = text }
        return checkNotNull(sender.prepareFromBox(NUMBER))
    }

    private fun sent(): Long = prepared().also { sender.handOver(it) }

    private fun result(
        id: Long,
        part: Int,
        code: Int = OK,
    ) = sender.result(ResultAddress(id, 1, part, ResultKind.SENT), code)

    private fun state(id: Long) = bench.record(id).state

    @Test
    fun `prepare saves the send in place of the draft, then writes a failed row`() {
        var seen: Pair<SendState, String?>? = null
        platform.calls.clear()
        val id = prepared()

        val record = bench.record(id)
        seen = record.state to bench.draft()

        assertEquals(SendState.UNDO_WAIT to null, seen)
        assertEquals(BOX_FAILED, platform.rows[record.rowId])
        assertEquals(listOf("insert"), platform.calls)
    }

    @Test
    fun `a refused row sends nothing and gives the text back`() {
        platform.refuseInsert = true
        bench.store.edit { drafts[NUMBER] = TEXT }

        assertNull(sender.prepareFromBox(NUMBER))

        assertEquals(TEXT, bench.draft())
        assertTrue(bench.records().isEmpty())
    }

    @Test
    fun `a reply goes without a draft and never deletes one`() {
        for (draft in listOf("half written", TEXT)) {
            bench.store.edit { drafts[NUMBER] = draft }

            assertEquals(ReplyEnd.HANDED_ON, sender.reply(NUMBER, TEXT))

            assertEquals(draft, bench.draft())
        }
        assertEquals(2, platform.calls.count { it.startsWith("send") })
    }

    @Test
    fun `a reply that cannot go is kept as a draft`() {
        platform.refuseInsert = true
        bench.store.edit { drafts[NUMBER] = "half written" }

        assertEquals(ReplyEnd.KEPT, sender.reply(NUMBER, TEXT))

        assertEquals("$TEXT\nhalf written", bench.draft())
        assertTrue(bench.records().isEmpty())
    }

    @Test
    fun `a reply that is refused is kept as a draft`() {
        assertEquals(ReplyEnd.KEPT, sender.reply("+910000000000", TEXT))

        assertEquals(TEXT, bench.store.read().drafts["+910000000000"])
        assertTrue(platform.calls.isEmpty())
    }

    @Test
    fun `a reply the lab cannot store goes into Android's store as not sent`() {
        bench.failWrites = true

        assertEquals(ReplyEnd.KEPT, sender.reply(NUMBER, TEXT))

        assertEquals(listOf(BOX_FAILED), platform.rows.values.toList())
        assertTrue(platform.calls.none { it.startsWith("send") })
    }

    @Test
    fun `a reply that can be kept nowhere is said to be lost`() {
        bench.failWrites = true
        platform.refuseInsert = true

        assertEquals(ReplyEnd.LOST, sender.reply(NUMBER, TEXT))

        assertTrue(Reason.LOST.ordinal.toLong() in bench.values(LabStep.ERROR))
    }

    @Test
    fun `a reply blocked at the hand-over is kept with its send`() {
        platform.roleHeld = false

        assertEquals(ReplyEnd.KEPT, sender.reply(NUMBER, TEXT))

        assertEquals(SendState.FAILED, bench.records().single().state)
    }

    @Test
    fun `result code 0 is not logged as an accepted part`() {
        val id = sent()

        result(id, 1)
        result(id, 2, code = 0)

        assertEquals(listOf(1_001_000L, 1_002_998L), bench.values(LabStep.SENT_RESULT))
    }

    @Test
    fun `only a made-up number and only an emulator`() {
        assertNull(sender.prepare("+910000000000", TEXT))
        platform.allowed = false
        assertNull(sender.prepare(NUMBER, TEXT))

        assertTrue(platform.calls.isEmpty())
    }

    @Test
    fun `the send is committed with its parts and the row moved before the hand-over`() {
        val id = prepared()
        var atHandOver: Triple<SendState, Int, Int?>? = null
        platform.onSend = {
            val record = bench.record(id)
            atHandOver = Triple(record.state, record.parts.size, platform.rows[record.rowId])
        }

        sender.handOver(id)

        assertEquals(Triple(SendState.SENDING, 3, BOX_OUTBOX), atHandOver)
        assertEquals(listOf(0L, 1L), bench.values(LabStep.HANDED_OVER))
    }

    @Test
    fun `a second hand-over of the same send does nothing`() {
        val id = sent()

        sender.handOver(id)

        assertEquals(1, platform.calls.count { it.startsWith("send") })
    }

    @Test
    fun `nothing is handed over without the role, the SIM, the commit or the box`() {
        val blocks =
            listOf<Pair<Reason, () -> Unit>>(
                Reason.ROLE to { platform.roleHeld = false },
                Reason.SIM_GONE to { platform.sims = listOf(2) },
                Reason.NO_SIM to { platform.sims = emptyList() },
                Reason.BOX to { platform.refuseBox = true },
            )
        blocks.forEach { (reason, block) ->
            bench = SendBench(folder.newFolder())
            val id = prepared()
            block()

            sender.handOver(id)

            assertEquals(SendState.FAILED, state(id))
            assertEquals(reason, bench.record(id).reason)
            assertTrue(platform.calls.none { it.startsWith("send") })
        }
    }

    @Test
    fun `a commit that fails hands nothing over`() {
        val id = prepared()
        bench.failWrites = true

        sender.handOver(id)

        assertTrue(platform.calls.none { it.startsWith("send") })
        assertEquals(SendState.UNDO_WAIT, state(id))
    }

    @Test
    fun `a hand-over that throws is unknown`() {
        val id = prepared()
        platform.onSend = { error("not to be logged") }

        sender.handOver(id)

        assertEquals(SendState.UNKNOWN, state(id))
    }

    @Test
    fun `results move the state and rewrite the box`() {
        val id = sent()

        result(id, 1)
        result(id, 2)
        assertEquals(SendState.SENDING, state(id))
        result(id, 3)

        assertEquals(SendState.SENT, state(id))
        assertEquals(BOX_SENT, platform.rows[bench.record(id).rowId])
        assertEquals(listOf(1_001_000L, 1_002_000L, 1_003_000L), bench.values(LabStep.SENT_RESULT))
    }

    @Test
    fun `delivery reports make it delivered, and an unknown part is ignored`() {
        val id = sent()
        (1..3).forEach { result(id, it) }

        sender.delivery(ResultAddress(id, 1, 9, ResultKind.DELIVERY), 0)
        (1..3).forEach { sender.delivery(ResultAddress(id, 1, it, ResultKind.DELIVERY), 0) }

        assertEquals(SendState.DELIVERED, state(id))
    }

    @Test
    fun `no result in ten minutes is unknown, and late results still count`() {
        val id = sent()
        platform.now += TEN_MINUTES
        sender.recover()
        assertEquals(SendState.SENDING, state(id))

        platform.now += 1
        sender.recover()
        assertEquals(SendState.UNKNOWN, state(id))
        assertEquals(BOX_FAILED, platform.rows[bench.record(id).rowId])

        result(id, 1)
        assertEquals(SendState.UNKNOWN, state(id))
        result(id, 2)
        result(id, 3)
        assertEquals(SendState.SENT, state(id))
    }

    @Test
    fun `a restart of the phone makes a send with no answer unknown`() {
        val id = sent()
        platform.boot++

        sender.recover()

        assertEquals(SendState.UNKNOWN, state(id))
        assertEquals(Reason.REBOOT, bench.record(id).reason)
    }

    @Test
    fun `after the app died during the undo time it is not sent`() {
        val id = prepared()
        val next = SmsSender(bench.store, bench.log, platform, process = 12)

        sender.recover()
        assertEquals(SendState.UNDO_WAIT, state(id))
        next.recover()

        assertEquals(SendState.FAILED, state(id))
        assertEquals(1, platform.rows.size)
        assertTrue(platform.calls.none { it.startsWith("send") })
    }

    @Test
    fun `two recoveries at once write one row`() {
        val id = prepared()
        bench.store.edit { sends.first().rowId = 0 }
        platform.rows.clear()
        val next = SmsSender(bench.store, bench.log, platform, process = 12)
        platform.onFind = {
            platform.onFind = {}
            next.recover()
        }

        next.recover()

        assertEquals(1, platform.rows.size)
        assertEquals(SendState.FAILED, state(id))
    }

    @Test
    fun `recovery writes the row only if it is absent`() {
        val id = prepared()
        bench.store.edit { sends.first().rowId = 0 }

        SmsSender(bench.store, bench.log, platform, process = 12).recover()

        assertEquals(1, platform.rows.size)
        assertEquals(platform.rows.keys.first(), bench.record(id).rowId)
    }

    @Test
    fun `undo gives the text back, before newer text, and removes the row`() {
        val id = prepared()
        bench.store.edit { drafts[NUMBER] = "newer" }

        assertTrue(sender.undo(id))

        assertEquals("$TEXT\nnewer", bench.draft())
        assertTrue(platform.rows.isEmpty())
        assertTrue(bench.records().isEmpty())
        assertEquals(listOf(TEXT.length + 6L), bench.values(LabStep.DRAFT_SAVED))
    }

    @Test
    fun `there is no undo after the hand-over`() {
        val id = sent()

        assertTrue(!sender.undo(id))

        assertNull(bench.draft())
    }

    @Test
    fun `a row left by an undo that was cut off is removed at the next start`() {
        val id = prepared()
        bench.store.edit { sends.first().state = SendState.DRAFT }

        SmsSender(bench.store, bench.log, platform, process = 12).recover()

        assertTrue(platform.rows.isEmpty())
        assertTrue(bench.records().none { it.id == id })
    }

    @Test
    fun `a record does not print its text or number`() {
        val id = prepared()

        val shown = bench.record(id).toString() + bench.store.read().toString()

        assertTrue(TEXT !in shown && NUMBER !in shown)
    }
}
