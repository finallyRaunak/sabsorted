package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.messaging.send.Forgotten
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

private const val STEPS = 110
private const val MOST_MESSAGES = 6

/** What the test knows of one message, by its text, which no other message has. */
private class Known(
    /** True times, which the clock's jumps do not touch. */
    val arrivedAt: Long,
    var binnedAt: Long = 0,
    var jumpedForward: Long = 0,
    var isAskedByHand: Boolean = false,
)

/**
 * Arrivals at freed ids, codes, the person's decisions between and in the middle of all steps, removals, clock
 * jumps with and without a restart, a lost role and ends of the process in any order. The laws:
 * nothing is deleted that is not in the bin at that moment, asked for by hand or with its limit passed; no
 * starred, kept or moved code is binned, and none younger than 24 true hours; every removal ends once the role
 * and the store are there.
 *
 * A clock set by less than a day is not a jump (DATA-37), so the jumps here are all longer than that.
 */
class RemovalRandomTest {
    @get:Rule(order = 0)
    val sync = SyncWorld()

    @get:Rule(order = 1)
    val folder = TemporaryFolder()

    private lateinit var world: RemovalWorld
    private lateinit var random: Random
    private val known = mutableMapOf<String, Known>()
    private val broken = mutableListOf<String>()
    private var asked: Pair<String, Deferred<Decided>>? = null
    private var trueNow = 0L
    private var arrived = 0
    private var where = ""
    private var mayDie = false
    private var byItself = 0
    private var byHand = 0
    private var codesBinned = 0

    @Test
    fun `nothing is ever removed or binned against the laws`() =
        runBlocking<Unit> {
            (1L..8L).forEach { run(it) }

            assertEquals(emptyList<String>(), broken)
            // All of these have to have happened for the laws to mean anything.
            assertTrue("$byItself $byHand $codesBinned", byItself > 0 && byHand > 0 && codesBinned > 0)
        }

    private suspend fun run(seed: Long) {
        println("RemovalRandomTest seed $seed")
        if (::world.isInitialized) sync.reset()
        world = RemovalWorld(sync, folder.newFolder())
        random = Random(seed)
        known.clear()
        watch()
        world.confirmed()
        repeat(STEPS) { number ->
            where = "seed $seed, step $number"
            val step = step()
            where += ", $step"
            answered()
        }
        settle()
    }

    private fun watch() {
        world.settings.values.value =
            world.settings.values.value
                .copy(deleteOldCodes = true)
        world.onDelete = { deleting(it) }
        world.onCodeBinned = { ref, before ->
            val message = checkNotNull(world.now(ref))
            val isTheirs =
                before?.starredAt != null || before?.keptAt != null ||
                    (before?.correctedCategory ?: Category.OTP) != Category.OTP
            law(!isTheirs, "a starred, kept or moved code was binned")
            law(trueNow - known.getValue(message.body).arrivedAt >= DAY, "a code was binned too young")
            binnedNow(message)
            codesBinned++
        }
        world.before = { name ->
            if (name in setOf("forget", "guard", "alert", "bin") && random.nextInt(6) == 0) {
                runBlocking { decide() }
            }
        }
        world.duringDelete = {}
    }

    private fun law(
        holds: Boolean,
        broke: String,
    ) {
        if (!holds) broken += "$where: $broke"
    }

    // Under the decision lock, just before the row goes.
    private suspend fun deleting(ref: MessageRef) {
        val message = world.now(ref) ?: return
        val one = known.getValue(message.body)
        val binAt = sync.noteAt(ref)?.binAt
        law(binAt != null, "deleted while not in the bin")
        if (one.isAskedByHand) {
            byHand++
        } else {
            law(binAt != null && world.phone.now - binAt >= 30 * DAY, "deleted before its limit by the clock")
            law(trueNow - one.binnedAt >= 30 * DAY - one.jumpedForward, "deleted too early")
            law(!world.phoneStateNow().isPurgeSuspended, "deleted while suspended")
            byItself++
        }
        // The person reaches for it at the worst moment. The act has to wait, and then say that it is gone.
        if (!mayDie && asked == null && random.nextInt(3) == 0) {
            val handle = sync.handle(message)
            asked =
                message.body to
                CoroutineScope(Dispatchers.Default).async { sync.decisions.takeOutOfBin(listOf(handle)) }
        }
    }

    private suspend fun answered() {
        val (body, answer) = asked ?: return
        asked = null
        val isThere = body in stored()
        law(isThere || answer.await().outcome != DecisionOutcome.DONE, "said to be taken out, and deleted")
        sync.catchUp.run()
    }

    // With the role and the store there, and time, no removal stays open.
    private suspend fun settle() {
        where += ", at the end"
        world.before = {}
        world.sends = { Forgotten.NONE }
        role(true)
        world.isRestoring = false
        world.isDownloadBusy = false
        repeat(3) {
            pass(2 * DAY)
            world.removal.confirmLimit(BinLimit.DAYS_30)
            pass(2 * DAY)
            world.removal.weekly()
        }
        law(world.work().isEmpty(), "a removal did not end: ${world.work().size}")
    }

    // Read whether the role is held or not: the laws are about what is on the phone.
    private suspend fun stored(): Map<String, StoredMessage> {
        val isReady = sync.store.ready
        sync.store.ready = true
        val stubs = (sync.store.stubs(MessageKind.SMS, 0, Int.MAX_VALUE) as StoreAnswer.Rows).value
        val messages = (sync.store.read(stubs.map { it.ref }) as StoreAnswer.Rows).value
        sync.store.ready = isReady
        return messages.associateBy { it.body }
    }

    private suspend fun one(): StoredMessage? = stored().values.toList().randomOrNull(random)

    @Suppress("CyclomaticComplexMethod") // One branch for each kind of step.
    private suspend fun step(): String =
        when (random.nextInt(100)) {
            in 0..13 -> "arrive".also { arrive() }
            in 14..35 -> "decide".also { decide() }
            in 36..42 -> "by hand".also { delete() }
            in 43..53 -> "due".also { mayEnd { world.removal.emptyDue() } }
            in 54..62 -> "weekly".also { mayEnd { world.removal.weekly() } }
            in 63..74 -> "days pass".also { pass(random.nextLong(40) * DAY) }
            in 75..79 -> "jump".also { jump(isNoted = random.nextBoolean()) }
            in 80..84 -> "restart".also { reboot(isJump = random.nextBoolean()) }
            in 85..88 -> "role".also { role(!world.phone.ready) }
            in 89..91 -> "restore".also { world.isRestoring = !world.isRestoring }
            in 92..94 -> "sending".also { sending(random.nextBoolean()) }
            else -> "confirm".also { world.removal.confirmLimit(BinLimit.DAYS_30) }
        }

    // Something the person does to one message.
    private suspend fun decide() {
        val message = one() ?: return
        if (!world.phone.ready) return
        val handle = sync.handle(message)
        when (random.nextInt(6)) {
            0 -> sync.decisions.setStarred(handle, random.nextBoolean())
            1 -> sync.decisions.moveTo(handle, if (random.nextBoolean()) Category.PEOPLE else Category.OTP, false)
            2, 3 -> bin(message)
            else -> rescue(message)
        }
        sync.catchUp.run()
    }

    private suspend fun arrive() {
        val messages = stored().values
        if (!world.phone.ready || messages.size >= MOST_MESSAGES) return
        // The lowest id that is free, so that ids are used again.
        val id = (1L..MOST_MESSAGES).first { free -> messages.none { it.ref.id == free } }
        val number = ++arrived
        val body =
            if (random.nextBoolean()) {
                "${482_000 + number} is your OTP to sign in. Do not share it."
            } else {
                "Made-up line number $number."
            }
        known[body] = Known(arrivedAt = trueNow)
        world.arrive(id, body, isRead = random.nextInt(4) > 0)
    }

    private suspend fun bin(message: StoredMessage) {
        if (sync.noteAt(message.ref)?.binAt != null) return
        world.binned(message)
        binnedNow(message)
    }

    private fun binnedNow(message: StoredMessage) {
        val one = known.getValue(message.body)
        one.binnedAt = trueNow
        one.jumpedForward = 0
        one.isAskedByHand = false
    }

    private suspend fun rescue(message: StoredMessage) {
        world.restore(message)
        known.getValue(message.body).isAskedByHand = false
    }

    private suspend fun delete() {
        val message = one() ?: return
        if (world.phone.ready && sync.noteAt(message.ref)?.binAt != null) {
            known.getValue(message.body).isAskedByHand = true
        }
        mayEnd { world.delete(message) }
    }

    private suspend fun mayEnd(work: suspend () -> Unit) {
        mayDie = random.nextInt(4) == 0
        if (mayDie) {
            world.ending(1 + random.nextInt(60), work)
            restart()
        } else {
            world.watched(work)
        }
        mayDie = false
    }

    private suspend fun restart() {
        world.restart()
        if (world.phone.ready) sync.sync.onAppOpened()
    }

    private fun pass(ms: Long) {
        world.pass(ms)
        trueNow += ms
    }

    private fun sending(isSending: Boolean) {
        world.sends = { if (isSending) Forgotten.SENDING else Forgotten.NONE }
    }

    private fun setClock() {
        val length = DAY + HOUR + random.nextLong(9 * DAY)
        val by = if (random.nextBoolean()) length else -length
        world.phone.now += by
        if (by > 0) known.values.forEach { it.jumpedForward += by }
    }

    // Noted as when the phone tells of the change, or left for whatever looks next.
    private suspend fun jump(isNoted: Boolean) {
        setClock()
        if (isNoted) world.clock.note()
    }

    private suspend fun reboot(isJump: Boolean) {
        pass(random.nextLong(2 * DAY))
        if (isJump) setClock()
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
