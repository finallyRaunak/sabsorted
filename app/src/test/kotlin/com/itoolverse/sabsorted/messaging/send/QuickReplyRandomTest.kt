package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

private const val RESPOND = "android.intent.action.RESPOND_VIA_MESSAGE"
private const val SEEDS = 250
private const val PLACES = 70
private const val LIVES = 3

/**
 * One choice on the call screen, with deaths at any step, the request given again, two SIMs, one of which may go,
 * a role that goes, a disk that is full and a journal that is damaged. At most one hand-over; the text is handed
 * over, or kept and told, or told as lost; and with a whole journal a sent one has no "Not sent" copy beside it.
 */
class QuickReplyRandomTest {
    private class Run(
        seed: Int,
    ) {
        val world = SendWorld()
        val random = Random(seed)
        private val named = listOf(null, 1, 2, 9).random(random)

        /** A write of a file failed, or the journal was spoilt: it may hold no note, or a wrong one. */
        private var isDamaged = false

        /** The request was given twice at once, which after a failure counts as a second choice. */
        private var isDoubled = false

        /** user.db gave no answer to a call of this life. */
        private var isDatabaseFailed = false

        /** A request given again found that neither user.db nor the store could say what was saved. */
        private var isLookUpLost = false

        private fun call(isAgain: Boolean): ReplyCall {
            val extras = mapOf("android.intent.extra.TEXT" to TEXT, "subscription" to named)
            val intent = OutsideIntent(RESPOND, "smsto:$CHAT", extras::get) { null }
            return replyCall(intent, isAgain, world.radio.elapsed)
        }

        // What can be wrong with a phone, each now and then.
        private fun spoil() {
            world.radio.simsUnknown = random.nextInt(8) == 0
            if (random.nextInt(8) == 0 && world.radio.active.size > 1) world.radio.active.removeAt(random.nextInt(2))
            world.store.hasAccess = random.nextInt(8) != 0
            world.store.refused.clear()
            if (random.nextInt(5) == 0) world.store.refused += StoreCall.entries.random(random)
            world.databasesThere.userThere = random.nextInt(10) != 0
            isDatabaseFailed = !world.databasesThere.userThere
            world.failsFiles = random.nextInt(10) == 0
            isDamaged = isDamaged || world.failsFiles
            val failsAt = if (random.nextInt(6) == 0) random.nextInt(1, 12) else 0
            var calls = 0
            world.failsDatabaseCall = { (++calls == failsAt).also { if (it) isDatabaseFailed = true } }
            world.store.losesInsertAnswer = random.nextInt(10) == 0
        }

        private fun spoilJournal() {
            val journal = File(world.folderRoot, "quick_replies")
            if (random.nextInt(12) != 0 || !journal.exists()) return
            isDamaged = true
            if (random.nextBoolean()) journal.delete() else journal.writeText("damaged")
        }

        /** True when the process ended before the request was. */
        private fun deliver(
            quick: QuickReply,
            isAgain: Boolean,
        ): Boolean {
            var isEnded = false
            try {
                runBlocking {
                    quick.handle(call(isAgain)) {
                        world.point()
                        isEnded = true
                    }
                }
            } catch (expected: Killed) {
                return !isEnded
            }
            assertTrue("did not end", isEnded)
            return false
        }

        private fun noteLookUp() {
            val isStoreSilent = !world.store.hasAccess || StoreCall.FIND in world.store.refused
            isLookUpLost = isLookUpLost || (isDatabaseFailed && isStoreSilent)
        }

        fun live(
            seed: Int,
            counts: Counts,
        ) {
            if (random.nextBoolean()) world.radio.takeOut(2)
            spoil()
            var quick = world.newQuickReply()
            var isAgain = false
            for (life in 1..LIVES) {
                val isDoomed = life < LIVES && random.nextBoolean()
                world.dieAt = if (isDoomed) world.points + random.nextInt(1, PLACES) else Int.MAX_VALUE
                val isEnded = deliver(quick, isAgain)
                if (isAgain) noteLookUp()
                if (!isEnded) break
                world.restart()
                if (random.nextBoolean()) spoil()
                spoilJournal()
                if (random.nextBoolean()) runBlocking { world.sender.recover() }
                quick = world.newQuickReply()
                isAgain = true
            }
            world.dieAt = Int.MAX_VALUE
            // The same request a second time, right away.
            if (!isAgain && random.nextInt(4) == 0) {
                isDoubled = true
                deliver(quick, isAgain = false)
            }
            check(seed, counts)
        }

        // The phone is well again, and what waited for a row gets one.
        private fun heal() {
            world.radio.simsUnknown = false
            world.store.hasAccess = true
            world.store.refused.clear()
            world.databasesThere.userThere = true
            world.failsDatabaseCall = { false }
            world.failsFiles = false
            world.restart()
            runBlocking { world.sender.recover() }
        }

        private fun check(
            seed: Int,
            counts: Counts,
        ) {
            heal()
            val handed = world.radio.handOvers.size
            assertTrue("seed $seed: handed over $handed times", handed <= 1)
            val inDraft =
                world
                    .draftText()
                    .orEmpty()
                    .lines()
                    .count { it == TEXT }
            val copies =
                inDraft +
                    world.store.rows.values
                        .count { it.body == TEXT }
            if (handed == 0) {
                val isKept = copies > 0 || world.sends().any { it.body == TEXT }
                assertTrue("seed $seed: nothing told, kept $isKept", world.told.isNotEmpty())
                assertTrue("seed $seed: gone, told ${world.told}", isKept || Told.LOST in world.told)
            }
            if (copies < 2) return
            val isSent = handed == 1
            counts.add(isSent, isDamaged, isDoubled)
            // It may then have gone or not: a second copy that says so is true.
            val isToldInDoubt = isLookUpLost && world.sureness.lastOrNull() == false
            val isFault = isSent && !isDamaged && !isDoubled && !isToldInDoubt
            assertTrue("seed $seed: sent, and a Not sent copy beside it", !isFault)
        }
    }

    /** How often a text was there twice, by what had happened. */
    private class Counts {
        val seen = sortedMapOf<String, Int>()

        fun add(
            isSent: Boolean,
            isDamaged: Boolean,
            isDoubled: Boolean,
        ) {
            val what = if (isSent) "sent and a Not sent copy" else "kept twice"
            val why =
                if (isDamaged) {
                    "damaged journal"
                } else if (isDoubled) {
                    "given twice"
                } else {
                    "other"
                }
            seen.merge("$what, $why", 1, Int::plus)
        }
    }

    @Test
    fun oneChoiceIsHandedOverAtMostOnceAndNeverGoesWithoutAWord() {
        val counts = Counts()
        repeat(SEEDS) { seed ->
            val run = Run(seed)
            run.world.use { run.live(seed, counts) }
        }
        println("$SEEDS seeds: ${counts.seen}")
    }
}
