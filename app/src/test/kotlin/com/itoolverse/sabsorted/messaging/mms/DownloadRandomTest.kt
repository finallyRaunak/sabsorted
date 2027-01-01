package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.fake.MmsCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val SEEDS = 100
private const val STEPS = 12
private const val ACTS = 17
private const val REPEAT_ONE_IN = 200

/**
 * Late, doubled and missing results, refused writes, deaths, a lost role, expiry and "Delete forever". 300 seeds,
 * in three classes so that each stays quick.
 */
abstract class DownloadRandomRuns(
    private val first: Int,
) {
    @Test
    fun everyMessageStaysThereAsNoticeOrAsWholeMessageAndNeverAsBothForGood() {
        for (seed in first until first + SEEDS) {
            DownloadWorld().use {
                try {
                    SeededRun(it, Random(seed)).run()
                } catch (e: Throwable) {
                    throw AssertionError("seed $seed: ${e.message}", e)
                }
            }
        }
    }
}

class DownloadRandomTest : DownloadRandomRuns(0)

class DownloadRandomSecondTest : DownloadRandomRuns(SEEDS)

class DownloadRandomThirdTest : DownloadRandomRuns(2 * SEEDS)

private class SeededRun(
    private val world: DownloadWorld,
    private val random: Random,
) {
    /** By transaction id: how many of it must be visible, null while it must be exactly one in the end. */
    private val deleted = mutableMapOf<String, Int>()
    private val cameAtDelete = mutableMapOf<String, Int>()
    private val made = mutableListOf<String>()

    /** How many notices of each id came in: that many must be there in the end. */
    private val came = mutableMapOf<String, Int>()

    fun run() {
        add()
        if (random.nextBoolean()) add()
        // The network sends a notice again, at any place of the work: also just after its delete.
        world.meanwhile = { if (random.nextInt(REPEAT_ONE_IN) == 0) repeatNotice(made.random(random)) }
        repeat(STEPS) {
            if (random.nextInt(5) == 0) world.dieAt = world.points + random.nextInt(1, 120)
            try {
                act()
            } catch (expected: Killed) {
                world.restart()
            }
            world.dieAt = Int.MAX_VALUE
            check()
        }
        world.meanwhile = {}
        settle()
    }

    private fun add() {
        val id = "T${made.size + 1}"
        made += id
        arrive(id)
    }

    private fun arrive(id: String) {
        came.merge(id, 1, Int::plus)
        world.notice(id, "$PLACE/$id", expiresAtMs = world.now + 90 * MINUTE, isSeen = random.nextBoolean())
    }

    // As receiving does: one that is still waiting is not saved again.
    private fun repeatNotice(id: String) {
        val wasReady = world.phone.ready
        world.phone.ready = true
        val notice = Notice(id, "$PLACE/$id", LAB_SENDER, null, 1, null, 100)
        val waiting = (world.pictures.findNotice(notice) as? StoreAnswer.Rows)?.value
        if (waiting?.isEmpty() == true) {
            world.meanwhile.also { again ->
                world.meanwhile = {}
                arrive(id)
                world.meanwhile = again
            }
        }
        world.phone.ready = wasReady
    }

    private fun idOf(call: MmsCall) = call.location.substringAfterLast('/')

    private fun body(id: String) = "Hello $id, made up"

    @Suppress("CyclomaticComplexMethod") // One branch for each thing that can happen.
    private fun act() {
        val calls = world.port.fetches
        when (random.nextInt(ACTS)) {
            0 -> world.notices().randomOrNull(random)?.let { world.fetch(it.ref) }

            1 -> world.notices().randomOrNull(random)?.let { world.fetch(it.ref, byPerson = true) }

            2 -> calls.lastOrNull()?.let { world.answer(textMessage(body(idOf(it))), it) }

            // Late, or a second time.
            3 -> calls.randomOrNull(random)?.let { world.answer(textMessage(body(idOf(it))), it) }

            4 -> calls.randomOrNull(random)?.let { world.answer(singlePartMessage(body(idOf(it))), it) }

            5 -> calls.randomOrNull(random)?.let { world.answer(null, it, isSent = false) }

            6 -> calls.randomOrNull(random)?.let { world.answer(refusal(), it) }

            7 -> calls.randomOrNull(random)?.let { world.files.write(it.file, textMessage(body(idOf(it)))) }

            8 -> passTime()

            9 -> world.recover()

            10 -> refuse()

            11 -> world.phone.ready = !world.phone.ready

            12 -> world.restart()

            13 -> if (world.port.answers.isNotEmpty()) world.sent(random.nextBoolean())

            14 -> if (random.nextInt(3) == 0) deleteForever()

            15 -> calls.randomOrNull(random)?.let { world.files.write(it.file, unreported(idOf(it))) }

            else -> if (made.size < 3) add()
        }
    }

    // A file that Android wrote and told nothing of: cut, of one part, or nothing readable.
    private fun unreported(id: String): ByteArray {
        val whole = textMessage(body(id))
        return when (random.nextInt(3)) {
            0 -> whole.copyOf(random.nextInt(1, whole.size))
            1 -> singlePartMessage(body(id))
            else -> byteArrayOf(1, 2, 3)
        }
    }

    private fun passTime() {
        val passed = listOf(1, 11, 200).random(random) * MINUTE
        world.now += passed
        world.port.elapsed += passed
        if (random.nextInt(4) == 0) world.port.boot++
    }

    private fun refuse() {
        when (random.nextInt(5)) {
            0 -> world.tables.refusedMessages = 1
            1 -> world.tables.refusedParts = 1
            2 -> world.tables.refusesUpdates = !world.tables.refusesUpdates
            3 -> world.tables.refusesDeletes = !world.tables.refusesDeletes
            else -> allow()
        }
    }

    private fun allow() {
        world.tables.refusedMessages = 0
        world.tables.refusedParts = 0
        world.tables.refusesUpdates = false
        world.tables.refusesDeletes = false
    }

    private fun idOf(message: StoredMessage): String =
        message.notice?.transactionId ?: message.body.substringAfter("Hello ").substringBefore(',')

    private fun visibleIds() = (world.notices() + world.inbox()).map(::idOf)

    private fun deleteForever() {
        val message = (world.notices() + world.inbox()).randomOrNull(random) ?: return
        val id = idOf(message)
        val ref = MessageRef(MessageKind.MMS, message.ref.id)
        if (world.end(ref)) {
            world.android.remove(MessageKind.MMS, ref.id)
            deleted[id] = visibleIds().count { it == id }
            cameAtDelete[id] = came.getValue(id)
        }
    }

    private fun check() {
        val wasReady = world.phone.ready
        world.phone.ready = true
        // Read once, as each read is the whole store.
        val shown = world.all().filter { it.notice != null || it.box == MessageBox.INBOX }
        val ids = shown.map(::idOf)
        made.filterNot { it in deleted }.forEach { assertTrue("$it is gone", it in ids) }
        shown.filter { it.notice == null }.forEach { assertEquals("half a message", body(idOf(it)), it.body) }
        world.phone.ready = wasReady
    }

    private fun settle() {
        allow()
        world.phone.ready = true
        repeat(2) {
            world.recover()
            world.notices().forEach { world.fetch(it.ref, byPerson = true) }
            // The newest fetch of each message: the older ones have had their turns above.
            world.port.fetches.associateBy { it.location }.values.toList().forEach {
                world.answer(textMessage(body(idOf(it))), it)
            }
            world.recover()
            if (world.port.answers.isNotEmpty()) world.sent()
            world.now += 11 * MINUTE
            world.port.elapsed += 11 * MINUTE
        }
        val ids = visibleIds()
        made.forEach { id ->
            val count = ids.count { it == id }
            val wanted = deleted[id]?.plus(came.getValue(id) - cameAtDelete.getValue(id)) ?: came.getValue(id)
            assertTrue("$id: $count of $wanted", if (id in deleted) count <= wanted else count == wanted)
        }
        assertEquals("notices left", emptyList<String>(), world.notices().map(::idOf) - deleted.keys)
        assertEquals("drafts", 0, world.drafts().size)
        assertEquals("files", emptyList<String>(), world.fileNames().filter { it.startsWith("f") })
    }
}
