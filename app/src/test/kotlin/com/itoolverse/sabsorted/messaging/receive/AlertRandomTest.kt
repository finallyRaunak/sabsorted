package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import com.itoolverse.sabsorted.parser.AlertChannel
import com.itoolverse.sabsorted.parser.MessageSorter
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

private const val HALF = 150
private const val MOVES = 14
private const val BLOCKED = "+91 00000 22222"
private const val MUTED = "+91 00000 33333"

/**
 * Messages of ours and of another app, codes, blocked and muted senders, held files, a clock that jumps by
 * hours, the role lost and given back, a store that cannot be read and starts at any time. In the end each of
 * ours was alerted or held back on purpose, and none rang more often than the process ended.
 */
abstract class AlertRandomRuns(
    private val seeds: IntRange,
) {
    @get:Rule
    val folder = TemporaryFolder()

    private val sorter = MessageSorter()

    @Test
    fun noneOfOursIsSilentAndNoneRingsTooOften() = seeds.forEach { Run(it).play() }

    private enum class Kind { OURS, BLOCKED, MUTED, THEIRS, PICTURE }

    private inner class Run(
        private val seed: Int,
    ) {
        private val random = Random(seed)
        private val world = CheckWorld(sorter)
        private val life = AlertLife(world, folder.newFolder("$seed"))
        private val sent = mutableMapOf<String, Kind>()

        private val pictures = mutableListOf<MessageRef>()

        /** A tag for each sound made while the store took no write: its mark was refused. */
        private val unmarked = mutableListOf<String>()

        /** Bodies that had sounded, and had no row written as alerted, when a process ended. */
        private val unnoted = mutableSetOf<String>()

        /** How far the clock has been moved, in all. It stays within hours of where it began. */
        private var jumped = 0L

        fun play() {
            val none = AlertState()
            val keyOf = { sender: String -> none.senderKeyOf(sender, null, world.numberFormatter())!! }
            world.state.state = AlertState(blocked = setOf(keyOf(BLOCKED)), muted = setOf(keyOf(MUTED)))
            world.set { copy(isSmsCreatorTrusted = true) }
            life.onEnd = ::noteEnd
            life.start()
            repeat(MOVES) {
                world.now += 1_000
                world.elapsed += 1_000
                move()
            }
            heal()
            repeat(2) {
                life.restart()
                life.start()
            }
            check()
        }

        @Suppress("CyclomaticComplexMethod") // One branch for each thing that can happen.
        private fun move() {
            if (random.nextInt(5) == 0) life.stepsLeft = random.nextInt(20)
            when (random.nextInt(14)) {
                0, 1 -> delivered(store = true)

                2 -> delivered(store = false)

                3 -> savedOnly()

                4 -> theirs()

                5 -> jump()

                6 -> role()

                7 -> world.store.android.failsSmsQueries = !world.store.android.failsSmsQueries

                8 -> savedTwice()

                9 -> deliveredTwice()

                10 -> picture()

                // With the rows there or not yet: a code may have sounded before its row.
                11 -> syncOrNot().also { life.restart() }

                12 -> syncOrNot().also { life.dismiss() }

                else -> life.start(StartReason.entries.random(random))
            }
            life.stepsLeft = -1
        }

        private fun syncOrNot() {
            if (random.nextBoolean()) life.sync()
        }

        private fun noteEnd() {
            val noted =
                life.index.rows
                    .filterValues { it.isAlerted }
                    .keys
                    .mapNotNull { world.bodyOf(AlertKey.Row(it, 0)) }
                    .toSet()
            val sounded = world.alerts.sounds.toSet()
            world.alerts.posted
                .filter { it.key.tag in sounded }
                .mapNotNull { it.body }
                .filterNot { it in noted }
                .let(unnoted::addAll)
        }

        private fun body(): String {
            val number = 100_000 + sent.size
            return when (random.nextInt(4)) {
                0 -> OTP.replace("123456", "$number")
                1 -> "made up LATE $number"
                2 -> "made up SCAM $number"
                else -> "made up line $number"
            }
        }

        private fun senderOf(kind: Kind) =
            when (kind) {
                Kind.BLOCKED -> BLOCKED
                Kind.MUTED -> MUTED
                else -> SENDER
            }

        private fun ours() = listOf(Kind.OURS, Kind.OURS, Kind.OURS, Kind.BLOCKED, Kind.MUTED).random(random)

        // Without the role a delivery goes to the other app.
        private fun delivered(store: Boolean) {
            if (!world.ready) return theirs()
            val body = body()
            val kind = ours()
            world.store.refuses = !store
            val before = world.alerts.sounds.size
            life.deliver(body, senderOf(kind))
            if (!store) unmarked.addAll(world.alerts.sounds.drop(before))
            world.store.refuses = false
            // One that ended before it was saved is not here: the second announcement is for that.
            if (isThere(body)) sent[body] = kind
        }

        // Saved by the app, which ended before its alert.
        private fun savedOnly() {
            if (!world.ready) return theirs()
            val body = body()
            val kind = ours()
            world.floor.lowerTo(world.now)
            world.sms(body = body, at = world.now, sender = senderOf(kind))
            sent[body] = kind
        }

        // One delivery in two rows, as after a power cut: neither was alerted.
        private fun savedTwice() {
            if (!world.ready) return theirs()
            val body = body()
            val kind = ours()
            world.floor.lowerTo(world.now)
            repeat(2) { world.sms(body = body, at = world.now, sender = senderOf(kind)) }
            sent[body] = kind
        }

        private fun deliveredTwice() {
            if (!world.ready) return theirs()
            val body = body()
            val kind = ours()
            // The check for a repeat needs a store that can be read.
            val fails = world.store.android.failsSmsQueries
            world.store.android.failsSmsQueries = false
            repeat(2) { life.deliver(body, senderOf(kind)) }
            world.store.android.failsSmsQueries = fails
            if (isThere(body)) sent[body] = kind
        }

        // Downloaded, and not alerted yet.
        private fun picture() {
            if (!world.ready) return
            world.floor.lowerTo(world.now - 1_000)
            pictures.add(world.mms(world.now))
        }

        private fun theirs() {
            val body = body()
            world.sms(body = body, at = world.now, creator = "other.app")
            sent[body] = Kind.THEIRS
        }

        private fun jump() {
            val by = random.nextInt(-3, 4) * HOUR_MS
            if (kotlin.math.abs(jumped + by) > 6 * HOUR_MS) return
            jumped += by
            world.now += by
        }

        private fun role() {
            world.ready = !world.ready
            if (world.ready) life.start(StartReason.ROLE_REGAINED)
        }

        private fun heal() {
            world.ready = true
            world.store.android.failsSmsQueries = false
            world.store.refuses = false
        }

        private fun isThere(body: String) = world.heldBodies().contains(body) || world.storedBodies().contains(body)

        // Sounds allowed beyond one for each end of the process: one for each mark the store refused, and one
        // where a later process cannot know of the first (DATA-16): a late code whose first alert was off the
        // codes channel, with a process ended before its row said so, or one that sounded while it was held and
        // has no file left.
        private fun more(
            body: String,
            posted: List<NewAlert>,
        ): Int {
            val tags = posted.map { it.key.tag }.toSet()
            val isLate = "LATE" in body && posted.firstOrNull()?.channel != AlertChannel.CODES && body in unnoted
            val files =
                world.held
                    .list()
                    .map { it.id }
                    .toSet()
            val isFileGone = posted.any { alert -> (alert.key as? AlertKey.Held)?.let { it.fileId !in files } == true }
            return unmarked.count { it in tags } + listOf(isLate, isFileGone).count { it }
        }

        @Suppress("CyclomaticComplexMethod") // One check for each kind of message.
        private fun check() {
            assertTrue("seed $seed: updated what showed nowhere", world.alerts.updatedUnlisted == 0)
            pictures.forEach { ref ->
                val posted = world.alerts.posted.filter { (it.key as? AlertKey.Row)?.ref == ref }
                val isCounted = world.alerts.counted.any { it is AlertKey.Row && it.ref == ref }
                val tags = posted.map { it.key.tag }.toSet()
                val sounds = world.alerts.sounds.count { it in tags }
                assertTrue("seed $seed: picture silent", sounds > 0 || isCounted)
                // And one for each mark the store refused.
                val most = 1 + life.deaths + unmarked.count { it in tags }
                assertTrue("seed $seed: picture $sounds sounds, ${life.deaths} ends", sounds <= most)
                assertTrue("seed $seed: picture as waiting", posted.all { it.content == AlertContent.TEXT })
            }
            sent.forEach { (body, kind) ->
                val posted = world.alerts.posted.filter { it.body == body }
                val tags = posted.map { it.key.tag }.toSet()
                val sounds = world.alerts.sounds.count { it in tags }
                val isCounted = world.alerts.counted.any { it is AlertKey.Row && world.bodyOf(it) == body }
                val where = "seed $seed, $kind: $sounds sounds, ${life.deaths} ends"
                when (kind) {
                    Kind.OURS, Kind.PICTURE -> {
                        assertTrue("$where: silent", sounds > 0 || isCounted)
                        assertTrue("$where: too often", sounds <= 1 + more(body, posted) + life.deaths)
                    }

                    // A code sounds whatever the mute.
                    Kind.MUTED -> {
                        val isCode = "OTP" in body || "LATE" in body
                        assertTrue(
                            "$where: silent",
                            if (isCode) {
                                sounds > 0 || isCounted
                            } else {
                                posted.isNotEmpty() ||
                                    isCounted
                            },
                        )
                        // Its mark does not show that a muted code was heard: a later process may sound it again.
                        val again = if (body in unnoted) 1 else 0
                        val most = if (isCode) 1 + more(body, posted) + again + life.deaths else 0
                        assertTrue("$where: too often", sounds <= most)
                    }

                    Kind.BLOCKED, Kind.THEIRS -> {
                        assertTrue("$where: rang", sounds == 0 && !isCounted)
                    }
                }
            }
        }
    }
}

class AlertRandomTest : AlertRandomRuns(1..HALF)

class AlertRandomRestTest : AlertRandomRuns(HALF + 1..2 * HALF)
