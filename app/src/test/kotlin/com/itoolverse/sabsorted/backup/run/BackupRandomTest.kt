package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.data.fake.Died
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val SEED = 20_270_101
private const val SERIES = 100
private const val STEPS = 5

/**
 * Backups, ends in the middle of them, files taken or renamed by somebody else, fewer messages, answers and a
 * clock that jumps, in any order. The law: while a good backup is on disk, nothing the app does leaves none.
 */
class BackupRandomTest {
    @get:Rule
    val world = BackupWorld()

    private var random = Random(SEED)
    private val good = HashSet<String>()

    /** The files that were good once, so that a cut one is not taken for good again. */
    private val seen = HashSet<String>()
    private val done = mutableListOf<String>()

    private fun reset() {
        world.folder.step = {}
        world.folder.files.clear()
        world.write { db -> db.backups().all().forEach { db.backups().delete(it.seq) } }
        world.messages(10)
        good.clear()
        seen.clear()
        done.clear()
        begin()
    }

    // Each series starts from backups that are there, half of them with a question about a much smaller one.
    private fun begin() {
        repeat(2) { world.nextDay() }
        if (random.nextBoolean()) {
            world.messages(1)
            repeat(1 + random.nextInt(2)) { world.nextDay() }
        }
        noteGood()
    }

    // A file is good once a record said so of it, and it was read back whole then.
    private fun noteGood() {
        world
            .records()
            .filter { it.verifiedAt != null }
            .mapNotNull { it.uri }
            .filter { it in world.folder.files && seen.add(it) }
            .forEach {
                world.read(it)
                good.add(it)
            }
    }

    private fun isOneThere() = good.any { it in world.folder.files }

    private fun ending(arm: () -> Unit) {
        arm()
        val isDead = runCatching { world.nextDay() }.exceptionOrNull() is Died
        world.folder.step = {}
        if (isDead || world.driver.died) world.start()
    }

    private fun someFile() =
        world.folder.files.keys
            .toList()
            .randomOrNull(random)

    private fun appStep(): String =
        when (random.nextInt(7)) {
            0, 1, 2 -> {
                world.nextDay()
                "run"
            }

            3 -> {
                val at = 1 + random.nextInt(24)
                var seen = 0
                ending {
                    world.folder.step = {
                        if (world.driver.died || ++seen == at) {
                            world.driver.dieAt = 0
                            throw Died()
                        }
                    }
                }
                "end at folder step $at"
            }

            4 -> {
                val at = 1 + random.nextInt(12)
                ending { world.driver.dieAt = world.driver.steps + at }
                "end at database write $at"
            }

            5 -> {
                val keep = random.nextBoolean()
                runBlocking { world.runner.rotation.answer(keep) }
                "answer keep=$keep"
            }

            else -> {
                world.start()
                runBlocking { world.runner.cleanUp() }
                "a new start"
            }
        }

    private fun delete(files: List<String>): String? {
        files.forEach { world.folder.files.remove(it) }
        return "delete $files".takeIf { files.isNotEmpty() }
    }

    private fun all() =
        world.folder.files.keys
            .toList()

    private fun outsideStep(): String? =
        when (random.nextInt(10)) {
            0 -> {
                delete(listOfNotNull(someFile()))
            }

            // The newest ones, which are those a rotation would count on.
            1, 2 -> {
                delete(all().takeLast(1 + random.nextInt(2)))
            }

            3 -> {
                someFile()?.let {
                    world.folder.files
                        .getValue(it)
                        .name += " (renamed)"
                    "rename $it"
                }
            }

            // Many or none, so that sharp drops are common.
            4, 5 -> {
                val count = listOf(0, 1, 10, 10).random(random)
                world.messages(count)
                "$count messages"
            }

            6 -> {
                val jump = (random.nextInt(800) - 400) * DAY
                world.now = maxOf(START, world.now + jump)
                "clock ${jump / DAY} days"
            }

            // A file that is cut short is no good backup any more.
            7 -> {
                someFile()?.let {
                    val file = world.folder.files.getValue(it)
                    file.bytes = file.bytes.copyOf(file.bytes.size / 2)
                    good.remove(it)
                    seen.add(it)
                    "cut $it"
                }
            }

            // The same header and length, and other content: only the digest tells.
            8 -> {
                someFile()?.let {
                    val bytes =
                        world.folder.files
                            .getValue(it)
                            .bytes
                    if (bytes.isNotEmpty()) bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
                    good.remove(it)
                    seen.add(it)
                    "change $it"
                }
            }

            else -> {
                null
            }
        }

    @Test
    fun `the app never leaves a phone without the good backup it had`() {
        println("seed $SEED")
        repeat(SERIES) { series ->
            random = Random(SEED + series)
            reset()
            repeat(STEPS) {
                outsideStep()?.let(done::add)
                val hadOne = isOneThere()
                done += appStep()
                noteGood()
                assertTrue("seed ${SEED + series}: $done", !hadOne || isOneThere())
            }
        }
    }
}
