package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val SEEDS = 80
private const val ACTS = 14
private const val OK = -1
private val PEOPLE = listOf(CHAT, "+910000000002", "+910000000003")

/**
 * Messages of several parts to several people, with results that are late, doubled, out of order or never come,
 * other tries, ends of the wait, restarts of the app and of the phone, and writes that fail.
 */
class SendResultRandomTest {
    @Test
    fun statesFollowWhatIsStoredAndNothingGoesTwice() {
        repeat(SEEDS) { seed -> SendWorld().use { Run(it, seed).play() } }
    }

    private class Run(
        private val world: SendWorld,
        private val seed: Int,
    ) {
        private val random = Random(seed)
        private val taps = HashMap<Long, Int>()
        private var acts = ""

        private val choices: List<Pair<String, () -> Unit>> =
            listOf(
                "send" to ::send,
                "result" to ::result,
                "result" to ::result,
                "result" to ::result,
                "result" to ::result,
                "report" to ::report,
                "report" to ::report,
                "retry" to ::retry,
                "retry" to ::retry,
                "wait" to { world.waitRunsOut(random.nextLong(RESULT_WAIT_MS * 2)) },
                "restart" to ::restart,
            )

        fun play() {
            world.radio.partLength = 1 + random.nextInt(TEXT.length)
            world.reports = true
            send()
            repeat(ACTS) {
                val failure = random.nextInt(FAILURES)
                val (name, act) = choices.random(random)
                acts += " $name/$failure"
                val stored = world.storedResults()
                arm(failure)
                act()
                heal()
                world.assertKept(where(), stored)
                world.radio.handOvers
                    .groupingBy { it.sent.first().send }
                    .eachCount()
                    .forEach { (id, count) -> assertTrue("${where()}: sent twice", count <= taps.getValue(id)) }
            }
            world.startAgainAndWaitItOut(where())
        }

        private fun arm(failure: Int) {
            when (failure) {
                1, 2, 3 -> {
                    var calls = random.nextInt(CALLS)
                    world.failsDatabaseCall = { calls-- == 0 }
                }

                4 -> {
                    world.store.refused += StoreCall.SET_BOX
                }

                5 -> {
                    world.failStatement("UPDATE send SET state", 1)
                }

                6 -> {
                    world.failStatement("UPDATE OR ABORT `send_part`", 1)
                }
            }
        }

        private fun heal() {
            world.failsDatabaseCall = { false }
            world.store.refused.clear()
            world.driver.onStep = { _, _ -> }
        }

        private fun send() {
            world.draft()
            val to = PEOPLE.take(1 + random.nextInt(PEOPLE.size))
            val start = runBlocking { world.sender.fromBox(CHAT, to, 1) }
            val ids =
                when (start) {
                    is SendStart.HandedOver -> start.sendIds
                    is SendStart.NotSent -> start.sendIds
                    else -> emptyList()
                }
            ids.forEach { taps[it] = 1 }
        }

        private fun handsNothingOver(work: suspend () -> Unit) {
            val before = world.radio.handOvers.size
            runBlocking { work() }
            assertEquals("${where()}: a result handed over", before, world.radio.handOvers.size)
        }

        // Any hand-over, also an old one, and any of its parts, also one that was answered.
        private fun result() {
            val handOver = world.radio.handOvers.randomOrNull(random) ?: return
            val address = handOver.sent.random(random)
            val code = if (random.nextInt(3) > 0) OK else 1 + random.nextInt(4)
            handsNothingOver { world.sender.result(address, code, null) }
        }

        private fun report() {
            val address =
                world.radio.handOvers
                    .randomOrNull(random)
                    ?.delivered
                    ?.random(random) ?: return
            val status = listOf(-1, 0, 32, 64).random(random)
            handsNothingOver { world.sender.delivery(address, status) }
        }

        private fun retry() {
            val send =
                world
                    .sends()
                    .filter { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
                    .randomOrNull(random) ?: return
            val wentAlready =
                world
                    .storedResults()
                    .entries
                    .filter { it.key.first == send.id }
                    .groupBy { it.key.second }
                    .values
                    .any { attempt -> attempt.all { it.value.first == OK } }
            val before = world.radio.handOvers.size
            runBlocking { repeat(2) { world.sender.retry(send.id, null, send.attempt) } }
            val more = world.radio.handOvers.size - before
            assertTrue("${where()}: two hand-overs for two taps on one button", more <= 1)
            assertTrue("${where()}: another try of a message that went", !wentAlready || more == 0)
            taps.merge(send.id, more, Int::plus)
        }

        private fun restart() {
            if (random.nextBoolean()) world.radio.boot++
            world.restart()
            handsNothingOver { world.sender.recover() }
        }

        private fun where() = "seed $seed:$acts"
    }

    private companion object {
        const val FAILURES = 12
        const val CALLS = 6
    }
}
