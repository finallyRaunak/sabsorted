package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val RESPOND = "android.intent.action.RESPOND_VIA_MESSAGE"
private const val SEEDS = 250
private const val PLACES = 70
private const val LIVES = 3

/**
 * One choice on the call screen, with deaths at any step, the request given again, two SIMs, a role that goes and
 * a disk that is full. At most one hand-over; and the text is handed over, or kept and told, or told as lost.
 */
class QuickReplyRandomTest {
    private class Run(
        seed: Int,
    ) {
        val world = SendWorld()
        val random = Random(seed)
        private val named = listOf(null, 1, 2, 9).random(random)

        private fun call(isAgain: Boolean): ReplyCall {
            val extras = mapOf("android.intent.extra.TEXT" to TEXT, "subscription" to named)
            return replyCall(OutsideIntent(RESPOND, "smsto:$CHAT", extras::get) { null }, isAgain)
        }

        // What can be wrong with a phone, each now and then.
        fun spoil() {
            world.radio.simsUnknown = random.nextInt(8) == 0
            world.store.hasAccess = random.nextInt(8) != 0
            world.store.refused.clear()
            if (random.nextInt(5) == 0) world.store.refused += StoreCall.entries.random(random)
            world.databasesThere.userThere = random.nextInt(10) != 0
            world.failsFiles = random.nextInt(10) == 0
            val failsAt = if (random.nextInt(6) == 0) random.nextInt(1, 12) else 0
            var calls = 0
            world.failsDatabaseCall = { ++calls == failsAt }
            world.store.losesInsertAnswer = random.nextInt(10) == 0
        }

        /** True when the process ended before the request was. */
        fun deliver(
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

        fun live(seed: Int) {
            if (random.nextBoolean()) world.radio.takeOut(2)
            spoil()
            var quick = world.newQuickReply()
            var isAgain = false
            for (life in 1..LIVES) {
                val isDoomed = life < LIVES && random.nextBoolean()
                world.dieAt = if (isDoomed) world.points + random.nextInt(1, PLACES) else Int.MAX_VALUE
                if (!deliver(quick, isAgain)) break
                world.restart()
                if (random.nextBoolean()) spoil()
                if (random.nextBoolean()) runBlocking { world.sender.recover() }
                quick = world.newQuickReply()
                isAgain = true
            }
            world.dieAt = Int.MAX_VALUE
            // The same request a second time, right away.
            if (!isAgain && random.nextInt(4) == 0) deliver(quick, isAgain = false)
            check(seed)
        }

        private fun check(seed: Int) {
            world.databasesThere.userThere = true
            world.failsDatabaseCall = { false }
            val handed = world.radio.handOvers.size
            assertTrue("seed $seed: handed over $handed times", handed <= 1)
            if (handed == 1) return
            val isKept =
                world.draftText() == TEXT ||
                    world.store.rows.values
                        .any { it.body == TEXT } ||
                    world.sends().any { it.body == TEXT }
            assertTrue("seed $seed: nothing told, kept $isKept", world.told.isNotEmpty())
            assertTrue("seed $seed: gone, told ${world.told}", isKept || Told.LOST in world.told)
        }
    }

    @Test
    fun oneChoiceIsHandedOverAtMostOnceAndNeverGoesWithoutAWord() {
        repeat(SEEDS) { seed ->
            val run = Run(seed)
            run.world.use { run.live(seed) }
        }
    }
}
