// The things that can happen, chosen by a seed. A step holds its own choices, so that one can be left out.

package com.itoolverse.sabsorted.messaging.sequence

import kotlin.random.Random

internal enum class Kind(
    val weight: Int,
) {
    SMS(12),
    ANNOUNCE(5),
    NOTICE(4),
    STORAGE(2),
    HELD_TRY(3),
    FETCH_ANSWER(5),
    DOWNLOAD_JOB(3),
    SEND(6),
    UNDO(2),
    TIME(8),
    RETRY(2),
    RESULT(7),
    PICTURE(3),
    PICTURE_RESULT(3),
    ALERT_TAP(7),
    CALL_REPLY(2),
    ROLE(2),
    RULE(5),
    CLOCK_SET(1),
    OPEN(4),
    DATABASE(4),
    RESTART(3),
    REBOOT(1),
    STORE_CHANGED(3),
    WAIT_JOB(2),
    LEAVE(1),

    // The long work, which only the runs of LongWorkTest hold: no weight here, so that the others stay as they were.
    BACKUP(0),
    EXPORT(0),
    RESTORE(0),
    IMPORT(0),
    RESTORE_TWICE(0),
    STOP_RESTORE(0),
    BIN(0),
    UNBIN(0),
    STAR(0),
    ARCHIVE(0),
    PIN(0),
    FOREVER(0),
    DAYS(0),
    CLOCK_JUMP(0),
    CONFIRM(0),
    DAMAGE(0),
    OTHER_APP(0),
    SWITCH(0),
    JOBS(0),
}

internal data class Step(
    val kind: Kind,
    val a: Int,
    val b: Int,
    /** The process ends after this many places; 0 for none. */
    val die: Int,
) {
    override fun toString() = "$kind($a,$b" + (if (die > 0) ",die=$die" else "") + ")"
}

private val TOTAL = Kind.entries.sumOf { it.weight }

internal fun steps(
    seed: Int,
    count: Int,
): List<Step> {
    val random = Random(seed)
    return List(count) {
        var pick = random.nextInt(TOTAL)
        val kind = Kind.entries.first { pick.also { _ -> pick -= it.weight } < it.weight }
        val die = if (random.nextInt(8) == 0) 1 + random.nextInt(if (random.nextBoolean()) 12 else 90) else 0
        Step(kind, random.nextInt(1_000), random.nextInt(1_000), die)
    }
}
