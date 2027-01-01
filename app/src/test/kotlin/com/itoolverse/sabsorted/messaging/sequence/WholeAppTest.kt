package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private const val SEEDS = 30

/** The fixed seeds are short, to stay quick; each of many seeds is a whole run. */
private const val SHORT = 12
private const val LONG = 40

/**
 * Receiving, sending, pictures, alerts and the data layer in one app over one phone, joined as the modules join
 * them, with the process ending inside any of it. For many seeds: WHOLE_APP_SEEDS=<count> and WHOLE_APP_FIRST.
 */
class WholeAppTest {
    @Test
    fun theLawsHoldWhateverHappensInWhateverOrder() {
        val first = System.getenv("WHOLE_APP_FIRST")?.toInt() ?: 0
        val count = System.getenv("WHOLE_APP_SEEDS")?.toInt() ?: SEEDS
        val length = if (System.getenv("WHOLE_APP_SEEDS") == null) SHORT else LONG
        val failures = sortedMapOf<String, MutableList<Int>>()
        val started = System.currentTimeMillis()
        for (seed in first until first + count) {
            val broken = run(seed, steps(seed, length)) ?: continue
            failures.getOrPut(broken.law) { mutableListOf() } += seed
        }
        println("$count seeds from $first in ${System.currentTimeMillis() - started} ms")
        if (failures.isEmpty()) return
        val report =
            failures.entries.joinToString("\n\n") { (law, seeds) ->
                val shortest = seeds.take(3).map { it to shrink(it, law, steps(it, length)) }.minBy { it.second.size }
                "$law: ${seeds.size} seeds ${seeds.take(20)}\n" + story(shortest.first, shortest.second)
            }
        fail(report)
    }

    /**
     * A known fault, shown as it is today: the first of two refused replies, cut off by the death of the process,
     * ends in the draft and also as "Not sent". Mending it means that giving a reply back records the hand-in mark.
     */
    @Test
    fun aRefusedReplyCutOffAndPushedDownIsAlsoMadeNotSent() {
        val steps =
            listOf(
                Step(Kind.SMS, 695, 435, 0),
                Step(Kind.STORAGE, 292, 382, 0),
                Step(Kind.ALERT_TAP, 228, 246, 34),
                Step(Kind.ALERT_TAP, 208, 151, 0),
            )
        World(712632).use { world ->
            world.play(steps)?.let { fail(story(712632, steps)) }
            val seen = Seen(world)
            val text =
                world.model.taps
                    .first()
                    .text
            val send = seen.sends.single { it.body == text }
            val draft = seen.drafts.single { text in it.body }
            assertEquals(SendState.FAILED, send.state)
            assertTrue("behind the later reply", draft.body.indexOf(text) > 0)
            assertTrue(
                "nothing handed over",
                world.phone.radio.handOvers
                    .isEmpty(),
            )
            val told = AlertKey.Problem(ProblemKind.UNSENT, send.id)
            assertTrue(
                "told",
                world.phone.android.posts
                    .any { it.tag == told.tag },
            )
            assertTrue(
                "as Not sent",
                world.process.send.failed
                    .isSendSure(told),
            )
        }
    }

    /** The accepted case of [storeWorksAgain]: muted after the first ring and before it. Twice, never three times. */
    @Test
    fun aHeldCodeOfAQuietSenderRingsTwiceAtMost() {
        val after =
            listOf(
                Step(Kind.STORAGE, 721, 170, 0),
                Step(Kind.SMS, 310, 906, 0),
                Step(Kind.RULE, 7, 559, 0),
                Step(Kind.ALERT_TAP, 618, 917, 0),
            )
        val before =
            listOf(
                Step(Kind.SMS, 700, 430, 0),
                Step(Kind.ALERT_TAP, 899, 397, 9),
                Step(Kind.STORAGE, 383, 906, 0),
                Step(Kind.RULE, 773, 716, 0),
                Step(Kind.SMS, 842, 324, 0),
                Step(Kind.ALERT_TAP, 112, 293, 0),
                Step(Kind.ROLE, 605, 386, 0),
                Step(Kind.RESTART, 905, 545, 7),
            )
        val between =
            listOf(
                Step(Kind.STORAGE, 324, 663, 0),
                Step(Kind.SMS, 30, 687, 0),
                Step(Kind.STORAGE, 284, 370, 0),
                Step(Kind.ALERT_TAP, 808, 537, 0),
                Step(Kind.RULE, 273, 554, 0),
            )
        listOf(5280 to after, 5501 to before, 700563 to between).forEach { (seed, steps) ->
            World(seed).use { world ->
                world.play(steps)?.let { fail(story(seed, steps)) }
                val code = world.model.sms.last()
                val tags = Seen(world).tagsOfBody(code.body).toSet() + code.heldTags
                assertEquals(
                    "seed $seed",
                    2,
                    world.phone.android.sounds
                        .count { it in tags },
                )
            }
        }
    }

    /** Sequences that each showed a fault put into the app, which the short seeds can pass by. */
    @Test
    fun theLawsHoldInTheSequencesThatHaveCaughtAFault() {
        CAUGHT.forEach { (name, case) ->
            val (seed, steps) = case
            run(seed, steps)?.let { fail("$name: " + story(seed, steps)) }
        }
    }
}
