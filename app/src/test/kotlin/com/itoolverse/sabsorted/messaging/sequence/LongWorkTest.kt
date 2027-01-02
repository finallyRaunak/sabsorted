package com.itoolverse.sabsorted.messaging.sequence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

private const val SEEDS = 10

private const val SHORT = 30
private const val LONG = 60
private const val PLACES = 14

private val WEIGHTS =
    mapOf(
        Kind.SMS to 10,
        Kind.ANNOUNCE to 2,
        Kind.NOTICE to 3,
        Kind.FETCH_ANSWER to 4,
        Kind.DOWNLOAD_JOB to 1,
        Kind.SEND to 2,
        Kind.TIME to 3,
        Kind.RESULT to 2,
        Kind.ALERT_TAP to 3,
        Kind.RULE to 3,
        Kind.ROLE to 1,
        Kind.DATABASE to 1,
        Kind.STORAGE to 1,
        Kind.RESTART to 2,
        Kind.REBOOT to 1,
        Kind.OPEN to 3,
        Kind.BACKUP to 9,
        Kind.EXPORT to 2,
        Kind.RESTORE to 5,
        Kind.IMPORT to 2,
        Kind.RESTORE_TWICE to 2,
        Kind.STOP_RESTORE to 1,
        Kind.BIN to 10,
        Kind.UNBIN to 3,
        Kind.STAR to 3,
        Kind.ARCHIVE to 2,
        Kind.PIN to 2,
        Kind.FOREVER to 4,
        Kind.DAYS to 7,
        Kind.CLOCK_JUMP to 2,
        Kind.CONFIRM to 5,
        Kind.DAMAGE to 1,
        Kind.OTHER_APP to 2,
        Kind.SWITCH to 2,
        Kind.JOBS to 4,
    )

// Short stories that chance alone seldom tells, each still with its own choices and ends of the process.
private val MOTIFS: List<(Random) -> List<Step>> =
    listOf(
        // A message binned while the clock was behind, and the clock put right.
        { random ->
            listOf(
                Step(Kind.CLOCK_JUMP, 0, 0, 0),
                Step(Kind.SMS, random.nextInt(1_000), random.nextInt(1_000), 0),
                Step(Kind.BIN, random.nextInt(1_000), 1, die(random)),
                Step(Kind.CLOCK_JUMP, 0, 1, die(random)),
                // A day, so that the wait after a jump is over.
                Step(Kind.DAYS, 0, 2, 0),
                Step(Kind.CONFIRM, 0, 1, die(random)),
                Step(Kind.JOBS, 0, 1, die(random)),
            )
        },
        // A picture message in a backup, gone from the phone, and brought back.
        { random ->
            listOf(
                Step(Kind.NOTICE, random.nextInt(1_000), random.nextInt(1_000), 0),
                Step(Kind.FETCH_ANSWER, 0, 1, 0),
                Step(Kind.BACKUP, 0, 2, 0),
                Step(Kind.OTHER_APP, random.nextInt(1_000), 4, 0),
                Step(Kind.RESTORE, 1, random.nextInt(1_000), 1 + random.nextInt(60)),
            )
        },
        // A code of a moment ago, gone from the phone and brought back.
        { random ->
            listOf(
                Step(Kind.SMS, random.nextInt(1_000), 3, 0),
                Step(Kind.BACKUP, 0, 2, 0),
                Step(Kind.OTHER_APP, random.nextInt(1_000), 4, 0),
                Step(Kind.RESTORE, 1, random.nextInt(1_000), die(random)),
                Step(Kind.OPEN, 0, 0, 0),
            )
        },
        // A limit confirmed while a restore that brings another has not ended.
        { random ->
            listOf(
                Step(Kind.CONFIRM, 2, 1, 0),
                Step(Kind.BACKUP, 0, 2, 0),
                Step(Kind.CONFIRM, 0, 1, 0),
                Step(Kind.RESTORE, 2, random.nextInt(1_000), 20 + random.nextInt(130)),
                Step(Kind.CONFIRM, 0, 1, die(random)),
                Step(Kind.JOBS, 0, 1, die(random)),
            )
        },
        // Old codes due to go while a restore has not ended.
        { random ->
            listOf(
                Step(Kind.SWITCH, 5, 1, 0),
                Step(Kind.SMS, random.nextInt(1_000), 3, 0),
                Step(Kind.BACKUP, 0, 2, 0),
                Step(Kind.RESTORE, 0, random.nextInt(1_000), 20 + random.nextInt(130)),
                Step(Kind.DAYS, 0, 2, die(random)),
            )
        },
    )

internal fun longSteps(
    seed: Int,
    count: Int,
): List<Step> {
    val random = Random(seed)
    val total = WEIGHTS.values.sum()
    val steps = mutableListOf<Step>()
    while (steps.size < count) {
        if (random.nextInt(25) == 0) steps += MOTIFS.random(random)(random) else steps += one(random, total)
    }
    return steps.take(count)
}

private fun die(random: Random) =
    if (random.nextInt(6) == 0) 1 + random.nextInt(if (random.nextBoolean()) 15 else 150) else 0

private fun one(
    random: Random,
    total: Int,
): Step {
    var pick = random.nextInt(total)
    val kind =
        WEIGHTS.entries
            .first { (_, weight) -> pick.also { _ -> pick -= weight } < weight }
            .key
    return Step(kind, random.nextInt(1_000), random.nextInt(1_000), die(random))
}

/**
 * The whole app with backup, restore, XML import and removal for good, among arrivals, decisions and the ends of
 * the process. For many seeds: WHOLE_APP_SEEDS=<count> and WHOLE_APP_FIRST.
 */
class LongWorkTest {
    @Test
    fun theLawsHoldThroughBackupRestoreAndRemoval() {
        val first = System.getenv("WHOLE_APP_FIRST")?.toInt() ?: 0
        val count = System.getenv("WHOLE_APP_SEEDS")?.toInt() ?: SEEDS
        val length = if (System.getenv("WHOLE_APP_SEEDS") == null) SHORT else LONG
        val failures = sortedMapOf<String, MutableList<Int>>()
        val tally = sortedMapOf<String, Int>()
        val started = System.currentTimeMillis()
        for (seed in first until first + count) {
            val broken =
                World(seed, isLong = true).use { world ->
                    world.play(longSteps(seed, length)).also {
                        world.long!!.counts.forEach { (name, times) -> tally.merge(name, times, Int::plus) }
                    }
                } ?: continue
            failures.getOrPut(broken.law) { mutableListOf() } += seed
        }
        println("$count seeds from $first in ${System.currentTimeMillis() - started} ms")
        tally.forEach { (name, times) -> println("  $name: $times") }
        if (failures.isEmpty()) return
        val report =
            failures.entries.joinToString("\n\n") { (law, seeds) ->
                val shortest =
                    seeds
                        .take(3)
                        .map { it to shrink(it, law, longSteps(it, length), isLong = true) }
                        .minBy { it.second.size }
                "$law: ${seeds.size} seeds ${seeds.take(20)}\n" + story(shortest.first, shortest.second, isLong = true)
            }
        fail(report)
    }

    // Two windows that chance seldom meets, told outright.
    @Test
    fun aClockPutRightAndARestoreCutAsItIsBegunHold() {
        val clock =
            listOf(
                Step(Kind.CLOCK_JUMP, 0, 1, 0),
                Step(Kind.SMS, 1, 1, 0),
                Step(Kind.BIN, 0, 1, 0),
                Step(Kind.CLOCK_JUMP, 0, 1, 0),
                Step(Kind.DAYS, 0, 2, 0),
                Step(Kind.CONFIRM, 0, 1, 0),
                Step(Kind.DAYS, 0, 2, 0),
                Step(Kind.JOBS, 0, 1, 0),
            )
        assertNull(run(0, clock, isLong = true)?.law)
        // The process ends at each place of the beginning in turn.
        val cut =
            (1..PLACES).mapNotNull { die ->
                val steps = listOf(Step(Kind.BACKUP, 0, 2, 0), Step(Kind.RESTORE, 1, 1, die))
                run(0, steps, isLong = true)?.let { die to it.law }
            }
        assertEquals(emptyList<Pair<Int, String>>(), cut)
    }
}
