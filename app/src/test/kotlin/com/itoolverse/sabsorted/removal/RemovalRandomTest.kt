package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.SyncWorld
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

private const val MINUTE = 60_000L
private const val STEPS = 150
private const val MOST_MESSAGES = 6

/** What the test knows of one message, by its text, which no other message has. */
private class Known(
    var isAskedByHand: Boolean = false,
    /** True time, which the clock's jumps do not touch. */
    var binnedAt: Long = 0,
    var jumpedForward: Long = 0,
)

/**
 * Bins, rescues, removals, arrivals at freed ids, clock jumps, restarts, a lost role and ends of the process in
 * any order. After every step: a message is gone only if the person asked for it by hand, or it was in the bin
 * for the confirmed time by a clock that did not jump.
 */
class RemovalRandomTest {
    @get:Rule(order = 0)
    val sync = SyncWorld()

    @get:Rule(order = 1)
    val folder = TemporaryFolder()

    private lateinit var world: RemovalWorld
    private lateinit var random: Random
    private val known = mutableMapOf<String, Known>()
    private var trueNow = 0L
    private var lastJump = Long.MIN_VALUE / 2
    private var arrived = 0
    private var byItself = 0
    private var byHand = 0

    @Test
    fun `only what was asked for, or was long enough in the bin, is ever gone`() =
        runBlocking<Unit> {
            (1L..10L).forEach { run(it) }

            // Both ways of removal have to have happened for the law to mean anything.
            assertTrue("$byItself $byHand", byItself > 0 && byHand > 0)
        }

    private suspend fun run(seed: Long) {
        println("RemovalRandomTest seed $seed")
        if (::world.isInitialized) sync.reset()
        world = RemovalWorld(sync, folder.newFolder())
        random = Random(seed)
        known.clear()
        world.confirmed()
        repeat(STEPS) { number ->
            val before = stored()
            val bins = before.mapValues { sync.noteAt(it.value.ref)?.binAt }
            val step = step()
            val after = stored()
            (before.keys - after.keys).forEach { check(it, bins[it], "seed $seed, step $number, $step") }
        }
    }

    private fun check(
        body: String,
        binAt: Long?,
        where: String,
    ) {
        val message = known.getValue(body)
        if (message.isAskedByHand) {
            byHand++
            return
        }
        assertTrue("$where: not in the bin", binAt != null)
        assertTrue("$where: too early by the clock", world.phone.now - checkNotNull(binAt) >= 30 * DAY)
        val waited = trueNow - message.binnedAt
        assertTrue("$where: too early, $waited", waited >= 30 * DAY - message.jumpedForward)
        assertTrue("$where: right after a jump", trueNow - lastJump >= DAY)
        byItself++
    }

    // Read whether the role is held or not: the law is about what is on the phone.
    private suspend fun stored(): Map<String, StoredMessage> {
        val isReady = sync.store.ready
        sync.store.ready = true
        val stubs = (sync.store.stubs(MessageKind.SMS, 0, Int.MAX_VALUE) as StoreAnswer.Rows).value
        val messages = (sync.store.read(stubs.map { it.ref }) as StoreAnswer.Rows).value
        sync.store.ready = isReady
        return messages.associateBy { it.body }
    }

    @Suppress("CyclomaticComplexMethod") // One branch for each kind of step.
    private suspend fun step(): String {
        val messages = stored().values.toList()
        val choice = random.nextInt(100)
        val one = messages.randomOrNull(random)
        return when {
            choice < 12 && messages.size < MOST_MESSAGES -> "arrive".also { arrive() }
            choice < 27 && one != null && world.phone.ready -> "bin ${one.ref.id}".also { bin(one) }
            choice < 33 && one != null && world.phone.ready -> "rescue ${one.ref.id}".also { rescue(one) }
            choice < 40 && one != null -> "by hand ${one.ref.id}".also { delete(one) }
            choice < 55 -> "due".also { mayEnd { world.removal.emptyDue() } }
            choice < 60 -> "weekly".also { mayEnd { world.removal.weekly() } }
            choice < 75 -> "days pass".also { pass(random.nextLong(40) * DAY) }
            choice < 80 -> "jump".also { jump() }
            choice < 85 -> "reboot".also { reboot() }
            choice < 89 -> "role".also { role(!world.phone.ready) }
            choice < 93 -> "restore".also { world.isRestoring = !world.isRestoring }
            else -> "confirm".also { world.removal.confirmLimit(BinLimit.DAYS_30) }
        }
    }

    private suspend fun arrive() {
        if (!world.phone.ready) return
        val id = (stored().values.maxOfOrNull { it.ref.id } ?: 0) + 1
        val body = "Made-up line number ${++arrived}."
        world.arrive(id, body)
        known[body] = Known()
    }

    private suspend fun bin(message: StoredMessage) {
        if (sync.noteAt(message.ref)?.binAt != null) return
        world.binned(message)
        val one = known.getValue(message.body)
        one.binnedAt = trueNow
        one.jumpedForward = 0
        one.isAskedByHand = false
    }

    private suspend fun rescue(message: StoredMessage) {
        world.restore(message)
        known.getValue(message.body).isAskedByHand = false
    }

    private suspend fun delete(message: StoredMessage) {
        if (world.phone.ready && sync.noteAt(message.ref)?.binAt != null) {
            known.getValue(message.body).isAskedByHand = true
        }
        mayEnd { world.delete(message) }
    }

    private suspend fun mayEnd(work: suspend () -> Unit) {
        if (random.nextInt(4) > 0) {
            work()
        } else {
            world.ending(1 + random.nextInt(60), work)
            restart()
        }
    }

    private suspend fun restart() {
        world.restart()
        if (world.phone.ready) sync.sync.onAppOpened()
    }

    private fun pass(ms: Long) {
        world.pass(ms)
        trueNow += ms
    }

    // The phone tells of a change of the time, and the clock's bookkeeping runs.
    private suspend fun jump() {
        val by = random.nextLong(-10 * DAY, 10 * DAY)
        world.phone.now += by
        if (by > 0) known.values.forEach { it.jumpedForward += by }
        if (by > DAY || by < -MINUTE) lastJump = trueNow
        world.clock.note()
    }

    private suspend fun reboot() {
        pass(random.nextLong(2 * DAY))
        world.boot++
        world.elapsed = HOUR
        restart()
        world.clock.note()
    }

    private fun role(isHeld: Boolean) {
        world.phone.ready = isHeld
        sync.store.ready = isHeld
    }
}
