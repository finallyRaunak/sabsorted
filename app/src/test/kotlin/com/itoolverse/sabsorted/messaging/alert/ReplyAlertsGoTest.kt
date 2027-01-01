package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import kotlin.random.Random

private const val SEEDS_FROM = 1L
private const val SEEDS = 30
private const val STEPS = 14

private fun unsent(id: Long) = AlertKey.Problem(ProblemKind.UNSENT, id).tag

private fun chooseSim(id: Long) = AlertKey.Problem(ProblemKind.CHOOSE_SIM, id).tag

/** An alert of a typed answer goes when its send is tried again or found sent, wherever a process ends. */
class ReplyAlertsGoTest {
    // The process ends once the send is saved, or once Android has the message.
    private fun AlertedPhone.typedAndEnded(isAtAndroid: Boolean) {
        rig.makeKey()
        rig.add()
        val end = { world.dieAt = world.points + 1 }
        if (isAtAndroid) world.atSend = end else world.atParts = end
        runCatching { rig.reply() }
        world.atSend = {}
        world.atParts = {}
    }

    // The start after it ends [point] steps in, and another follows. True where it got through before that.
    private fun AlertedPhone.startsAndEndsAt(point: Int): Boolean {
        rig.restart()
        world.dieAt = world.points + point
        runCatching { recover() }
        val isThrough = !world.isDead
        start()
        return isThrough
    }

    private fun atEveryPoint(sequence: AlertedPhone.(point: Int) -> Boolean) {
        var point = 0
        var isThrough = false
        while (!isThrough) isThrough = AlertedPhone().use { it.sequence(++point) }
    }

    private fun AlertedPhone.retriedAndSent(isClear: Boolean) {
        world.radio.throwsAfterRecording = !isClear
        retry(world.sends().single())
        world.radio.throwsAfterRecording = false
        if (isClear) accept(world.radio.handOvers.lastIndex)
    }

    private fun notSentThenRetried(isClear: Boolean) =
        atEveryPoint { point ->
            typedAndEnded(isAtAndroid = false)
            val isThrough = startsAndEndsAt(point)
            val id = world.sends().single().id
            assertEquals("point $point", true, shown[unsent(id)])

            retriedAndSent(isClear)

            assertFalse("point $point", unsent(id) in shown)
            isThrough
        }

    @Test
    fun notSentGoesWhenTheSendIsTriedAgainAndSent() = notSentThenRetried(isClear = true)

    @Test
    fun notSentGoesWhenTheNextTryGetsNoClearAnswer() = notSentThenRetried(isClear = false)

    @Test
    fun notSureGoesWhenTheResultComesLate() =
        atEveryPoint { point ->
            typedAndEnded(isAtAndroid = true)
            // The phone was started again, so nothing is waited for any more: it is in doubt.
            world.radio.boot++
            val isThrough = startsAndEndsAt(point)
            val id = world.sends().single().id
            assertEquals("point $point", false, shown[unsent(id)])

            accept(0)

            assertFalse("point $point", unsent(id) in shown)
            isThrough
        }

    @Test
    fun chooseASimHasTheSendsIdAndGoesWhenItIsTriedAgain() =
        atEveryPoint { point ->
            rig.makeKey()
            rig.add()
            world.dieAt = world.points + point
            runCatching { rig.reply(rig.want(subId = null)) }
            val isThrough = !world.isDead
            start()
            val send = world.sends().singleOrNull()
            if (send != null && send.state != SendState.SENT) {
                if (isThrough) assertEquals(setOf(chooseSim(send.id)), shown.keys)

                retriedAndSent(isClear = true)
            }
            assertEquals("point $point", emptySet<String>(), shown.keys)
            isThrough
        }

    // Typed answers, results, retries, starts, and an end of the process or a failed database anywhere.
    @Test
    fun whateverHappensNoAlertSaysWhatIsNotSo() {
        (SEEDS_FROM until SEEDS_FROM + SEEDS).forEach { seed ->
            AlertedPhone().use { Seeded(it, Random(seed), seed).run() }
        }
    }

    private class Seeded(
        val phone: AlertedPhone,
        val random: Random,
        val seed: Long,
    ) {
        val world = phone.world
        val wants = mutableListOf<AlertWant>()
        val retries = HashMap<String, Int>()
        val answered = HashSet<Int>()

        fun run() {
            phone.rig.makeKey()
            repeat(STEPS) { step() }
            world.failsDatabaseCall = { false }
            phone.start()
            world.waitRunsOut()
            phone.start()
            phone.look()
            check()
        }

        private fun step() {
            if (random.nextInt(4) == 0) world.dieAt = world.points + 1 + random.nextInt(60)
            if (random.nextInt(5) == 0) failDatabaseAfter(random.nextInt(8))
            runCatching { act() }.exceptionOrNull()?.let { if (it !is Killed && !world.isDead) throw it }
            if (world.isDead) phone.start()
            world.failsDatabaseCall = { false }
            world.radio.throwsAfterRecording = false
        }

        private fun failDatabaseAfter(calls: Int) {
            var left = calls
            world.failsDatabaseCall = { left-- == 0 }
        }

        private fun act() {
            when (random.nextInt(8)) {
                0, 1 -> type()
                2, 3 -> result()
                4, 5 -> retry()
                6 -> phone.start()
                else -> world.waitRunsOut()
            }
        }

        private fun type() {
            val isAgain = wants.isNotEmpty() && (wants.size == 3 || random.nextInt(3) == 0)
            if (isAgain) return typeAgain(wants.random(random))
            val n = wants.size + 1
            phone.rig.add(id = n.toLong())
            val subId = if (random.nextInt(4) == 0) null else 1
            wants += phone.rig.want("answer $n", "SMS:$n:$CAME_MS", n.toLong(), subId)
            phone.rig.reply(wants.last())
        }

        // Once the person was told it did not go, or may not have, typing it again is their second try.
        private fun typeAgain(want: AlertWant) {
            val text = want.text.orEmpty()
            val notGone = listOf(SendState.FAILED, SendState.UNKNOWN)
            val isNotGone = world.sends().any { it.body == text && (it.state in notGone || it.id in phone.told) }
            if (isNotGone) secondTry(text)
            phone.rig.reply(want)
        }

        private fun secondTry(text: String) {
            retries[text] = retries.getOrDefault(text, 0) + 1
        }

        private fun result() {
            val given = world.radio.handOvers.indices
            val open = given.filterNot { it in answered }
            if (open.isEmpty()) return
            val index = open.random(random)
            answered += index
            world.answer(index, if (random.nextBoolean()) RESULT_ACCEPTED else 1)
        }

        private fun retry() {
            val open = world.sends().filter { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
            val send = open.randomOrNull(random) ?: return
            secondTry(send.body.orEmpty())
            world.radio.throwsAfterRecording = random.nextInt(4) == 0
            phone.retry(send)
        }

        private fun check() {
            world.radio.handOvers.groupBy { it.parts.joinToString("") }.forEach { (text, given) ->
                assert(given.size <= 1 + retries.getOrDefault(text, 0)) { "seed $seed: $text handed over twice" }
            }
            world.sends().forEach { send ->
                if (send.state == SendState.SENT || send.state == SendState.DELIVERED) {
                    val left = listOf(unsent(send.id), chooseSim(send.id)).filter { it in phone.shown }
                    assert(left.isEmpty()) { "seed $seed: sent, and $left still shows" }
                }
                if (send.state == SendState.SENDING || send.state == SendState.UNKNOWN) {
                    assert(phone.shown[unsent(send.id)] != true) { "seed $seed: in doubt, and told as not sent" }
                }
            }
        }
    }
}
