package com.itoolverse.sabsorted.messaging.mms

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

private const val SEEDS = 250
private const val NOTICES = 2
private const val MOST_STEPS = 30

/**
 * Notices delivered and announced, processes that end at any step, a store that takes no notice, the same notice
 * sent again by the network and a quick fetch. Each notice is there in the end, once unless the network sent it
 * again after it was fetched, and it was alerted.
 */
class NoticeSecondChanceRandomTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun noNoticeIsLostOrDoubled() = (1..SEEDS).forEach(::play)

    private fun play(seed: Int) {
        val random = Random(seed)
        val world = NoticeWorld(folder.newFolder("$seed"))
        repeat(NOTICES) { index ->
            val bytes = noticeBytes('A' + index)
            val before = world.copies
            val soundsBefore = world.sounds.size
            // How often it was sent again once no notice of it waited, which is a new one to the app.
            var sentAfterFetch = 0

            fun chance() {
                if (random.nextInt(3) == 0) world.stepsLeft = random.nextInt(MOST_STEPS)
                world.failsInserts = random.nextInt(4) == 0
            }

            fun send() {
                chance()
                world.deliver(bytes)
                if (random.nextInt(4) == 0) world.fetch()
                if (random.nextInt(4) == 0) world.restart()
                // Android announces it whether the delivery ended well or not; its process is left to run.
                world.stepsLeft = -1
                world.announce(bytes)
            }

            send()
            repeat(random.nextInt(3)) {
                when (random.nextInt(3)) {
                    0 -> {
                        world.fetch()
                    }

                    1 -> {
                        world.restart()
                    }

                    else -> {
                        if (world.messages > before && world.waiting == 0) sentAfterFetch++
                        send()
                    }
                }
            }
            world.failsInserts = false
            world.restart()
            world.start()
            world.start()
            val made = world.copies - before
            assertTrue("seed $seed: notice $index lost", made >= 1)
            assertTrue("seed $seed: notice $index there $made times", made <= 1 + sentAfterFetch)
            assertTrue("seed $seed: notice $index silent", world.sounds.size > soundsBefore)
            world.fetch()
        }
    }
}
