package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.fake.FakeHeldNotices
import com.itoolverse.sabsorted.parser.MessageSorter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

private const val HALF = 150
private const val ROUNDS = 3
private const val MOST_ROWS = 20L
private const val RESERVE = 16 * 1024

/** Thrown at every step once the process has ended, so that nothing more is written. */
private class Ended : Error()

/** Held messages under every kind of failure, and deaths at every step: none lost, few doubled. */
abstract class HoldRandomRuns(
    private val seeds: IntRange,
) {
    @get:Rule
    val folder = TemporaryFolder()

    private val sorter = MessageSorter()

    @Test
    fun noMessageIsLostAndOnlyADeathOrAFailedMarkDoublesOne() = seeds.forEach { World(it).play() }

    private inner class World(
        private val seed: Int,
    ) {
        private val random = Random(seed)
        private val harness = ReceivingHarness(madeInAdvance(), reserveSize = RESERVE, sorter = sorter)
        private var memory = HoldMemory()

        /** By arrival time: whether a part of the message cannot be read. */
        private val messages = mutableMapOf<Long, Boolean>()
        private var deaths = 0
        private var stepsLeft = -1
        private var hasRole = true

        /** Deleted by the person while held messages were still being tried. */
        private val deleted = mutableSetOf<Long>()

        // The reserve and the floor are there already: making them waits for the disk, three hundred times.
        private fun madeInAdvance() =
            File(folder.root, "$seed").also {
                it.mkdirs()
                File(it, "reserve").writeBytes(ByteArray(RESERVE))
                File(it, "floor").writeText("0")
            }

        fun play() {
            harness.disk.isFast = true
            harness.onStep = {
                if (stepsLeft == 0) throw Ended()
                if (stepsLeft > 0) stepsLeft--
            }
            repeat(ROUNDS) { round() }
            heal()
            repeat(3) { run() }
            check()
        }

        private fun round() {
            heal()
            repeat(random.nextInt(3)) { arrive() }
            if (random.nextInt(5) == 0) deleteOne()
            val dies = random.nextInt(3) == 0
            fail()
            if (dies) stepsLeft = random.nextInt(14)
            run()
            if (dies && stepsLeft == 0) {
                deaths++
                stepsLeft = -1
                harness.restart()
                memory = HoldMemory()
            } else {
                stepsLeft = -1
                // Trying again with the same failures adds nothing.
                val rows = rows().size
                run()
                assertEquals("seed $seed: rows added by trying again", rows, rows().size)
            }
        }

        private fun arrive() {
            harness.clock += 1_000
            val isPartial = random.nextInt(4) == 0
            val text = listOf("hello", "code").random(random)
            val parts = if (isPartial) listOf("$SENDER|$text ", "bad") else listOf("$SENDER|$text")
            messages[harness.clock] = isPartial
            if (isPartial && random.nextInt(3) == 0) {
                val raw = delivery(*parts.toTypedArray())
                harness.held.hold(HeldMessage.RawSms(raw.pdus, raw.format, raw.subId, harness.clock))
                return
            }
            harness.store.refuses = random.nextInt(4) != 0
            harness.disk.isFull = random.nextInt(5) == 0
            // One that the full disk and the full reserve could not take is not held.
            val kept = harness.deliver(delivery(*parts.toTypedArray())).kept
            harness.store.refuses = false
            harness.disk.isFull = false
            // What a full disk and a full reserve did not take is not asked for later.
            if (kept == Kept.Nowhere) messages.remove(harness.clock)
            if (isPartial && kept != Kept.Nowhere) messages[harness.clock] = isNoted(harness.clock)
        }

        // Whether something of the parts that could not be read was kept, or noted at the row.
        private fun isNoted(at: Long) =
            harness.held.list().any { it.message.arrivedAtMs == at && it.message is HeldMessage.RawSms } ||
                rows().any { it.second == at && harness.held.isPartMissing(harness.store.smsRef(it.first), at) }

        private fun fail() {
            harness.store.refuses = random.nextInt(5) == 0
            harness.disk.isFull = random.nextInt(6) == 0
            harness.disk.isDeleteRefused = random.nextInt(5) == 0
            harness.disk.isBesideRefused = random.nextInt(5) == 0
            if (random.nextInt(3) == 0) harness.broken.addAll(listOf("findSms", "findSmsAnyText"))
            if (random.nextInt(4) == 0) harness.broken.add("setSeen")
            harness.isReserveUnreadable = random.nextInt(6) == 0
            hasRole = random.nextInt(6) != 0
            harness.store.ready = hasRole
        }

        private fun deleteOne() {
            val row = rows().randomOrNull(random) ?: return
            harness.store.remove(harness.store.smsRef(row.first))
            deleted.add(row.second)
        }

        private fun heal() {
            harness.store.refuses = false
            harness.disk.isFull = false
            harness.disk.isDeleteRefused = false
            harness.disk.isBesideRefused = false
            harness.broken.clear()
            harness.isReserveUnreadable = false
            hasRole = true
            harness.store.ready = true
        }

        private fun run(): Boolean =
            try {
                HoldRetry(
                    parts = harness,
                    receiver = harness.receiver,
                    inHand = harness.inHand,
                    notices = { FakeHeldNotices() },
                    reader = textReader,
                    appVersion = 7,
                    access =
                        object : SmsAccess {
                            override fun isReady() = hasRole
                        },
                    memory = memory,
                ).run()
            } catch (expected: Ended) {
                false
            }

        private fun rows(): List<Pair<Long, Long>> =
            (1L..MOST_ROWS).mapNotNull { id ->
                runCatching { id to harness.store.android.number(MessageKind.SMS, id, "date")!! }.getOrNull()
            }

        private fun check() {
            val rows = rows()
            // One deleted before its file was known to be stored may come back, after a death or a failed mark.
            val found = rows.map { it.second }.toSet()
            assertEquals("seed $seed: a message is missing", messages.keys - deleted, found - deleted)
            assertEquals("seed $seed: files left", 0, harness.held.list().size)
            val cut = messages.filterValues { it }.keys - deleted
            cut.forEach { assertTrue("seed $seed: a message is cut short without a word", isNoted(it)) }
            val extra = rows.size - (messages.keys - deleted).size
            val allowed = deaths + harness.failedMarks.size
            assertTrue("seed $seed: $extra extra rows for $allowed deaths and failed marks", extra <= allowed)
        }
    }
}

class HoldRandomTest : HoldRandomRuns(1..HALF)

class HoldRandomRestTest : HoldRandomRuns(HALF + 1..2 * HALF)
