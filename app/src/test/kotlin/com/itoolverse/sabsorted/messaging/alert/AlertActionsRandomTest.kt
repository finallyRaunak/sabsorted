package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val RUNS = 120
private const val STEPS = 8
private const val MESSAGES = 3

/**
 * Taps, double taps, intents given again, ends of the process, the role lost, app lock, a SIM taken out and ids
 * used again, in any order. The laws: an answer is handed over at most once; each is sent or told, or was not yet
 * noted when the process ended; and no message is touched but the one an intent names by id and date.
 */
class AlertActionsRandomTest {
    private class Run(
        val seed: Int,
    ) : AutoCloseable {
        private val random = Random(seed)
        private val rig = ReplyRig()
        private val given = mutableListOf<AlertWant>()

        /** The date of the message that has each id now. */
        private val dates = HashMap<Long, Long>()

        /** The messages an intent with their own date was given for. */
        private val named = mutableSetOf<Pair<Long, Long>>()
        private var texts = 0
        var sent = 0
        var told = 0
        var unnoted = 0
        var deaths = 0

        init {
            (1L..MESSAGES).forEach { add(it, CAME_MS) }
            rig.makeKey()
        }

        private fun sender(
            id: Long,
            date: Long,
        ) = "+91000000%02d%02d".format(id, date - CAME_MS)

        private fun add(
            id: Long,
            date: Long,
        ) {
            dates[id] = date
            rig.incoming.add(storedSms(id = id, address = sender(id, date), dateMs = date, subId = 1))
        }

        private fun actions() =
            AlertActions(
                settling = AlertSettling({ tag, _ -> rig.dismissed += tag }, {}, {}, {}),
                copy = { _, _ -> },
                read =
                    ReadAction(
                        rig.incoming,
                        object : SmsAccess {
                            override fun isReady() = rig.hasRole
                        },
                    ),
                reply = rig.action::reply,
            )

        private fun intent(): AlertWant {
            if (given.isNotEmpty() && random.nextInt(3) == 0) return given.random(random)
            val id = random.nextLong(MESSAGES.toLong()) + 1
            // Now and then of the message that had the id before.
            val date = if (random.nextInt(4) == 0) CAME_MS else dates.getValue(id)
            val kind = if (random.nextInt(4) == 0) TapKind.MARK_READ else TapKind.REPLY
            val text = "made-up answer $seed ${++texts}".takeIf { kind == TapKind.REPLY }
            val extras =
                mapOf(
                    EXTRA_TAG to "SMS:$id:$date",
                    EXTRA_HEARD to 7L,
                    EXTRA_SUB to 1 + random.nextInt(2),
                    EXTRA_SIM_SHOWN to random.nextBoolean(),
                    EXTRA_CHAT to sender(id, date).takeIf { random.nextInt(4) != 0 },
                )
            return alertWant(kind.name, extras::get) { text }!!.also { given += it }
        }

        private fun change() {
            when (random.nextInt(8)) {
                0 -> {
                    rig.hasRole = !rig.hasRole
                    rig.world.store.hasAccess = rig.hasRole
                }

                1 -> {
                    rig.privacy = AlertPrivacy(appLock = !rig.privacy.appLock)
                }

                2 -> {
                    rig.world.radio.takeOut(2)
                }

                3 -> {
                    val id = random.nextLong(MESSAGES.toLong()) + 1
                    val date = dates.getValue(id) + 1
                    rig.incoming.remove(MessageRef(MessageKind.SMS, id))
                    add(id, date)
                }
            }
        }

        private fun handed(text: String) =
            rig.world.radio.handOvers
                .filter { it.parts.joinToString("") == text }

        // What cannot be read for the length of one step.
        private fun hide() {
            if (random.nextInt(6) == 0) rig.world.databasesThere.userThere = false
            if (random.nextInt(8) == 0) rig.incoming.ready = false
            // And what stops being readable on the way: once the text is divided, or as Android is called.
            if (random.nextInt(8) == 0) rig.world.atParts = { rig.world.databasesThere.userThere = false }
            if (random.nextInt(8) == 0) rig.world.atSend = { rig.world.databasesThere.userThere = false }
        }

        private fun show(): Boolean {
            rig.world.atParts = {}
            rig.world.atSend = {}
            val wasHidden = !rig.world.databasesThere.userThere || !rig.incoming.ready
            rig.world.databasesThere.userThere = true
            rig.incoming.ready = true
            return wasHidden
        }

        private fun restart() {
            rig.restart()
            runBlocking { rig.world.sender.recover() }
            rig.recover()
        }

        fun step(step: Int) {
            change()
            val want = intent()
            val isFirst = want.text != null && handed(want.text).isEmpty() && !rig.isKept(want.text)
            val saidBefore = rig.said.size
            val row = want.key as AlertKey.Row
            named += row.ref.id to row.arrivedMs
            hide()
            val isDying = random.nextInt(4) == 0
            if (isDying) rig.world.dieAt = rig.world.points + 1 + random.nextInt(25)
            val isTwice = random.nextInt(4) == 0
            val actions = actions()
            runCatching {
                runBlocking {
                    val other = if (isTwice) async { actions.on(want) } else null
                    actions.on(want)
                    other?.await()
                }
            }
            val isDead = rig.world.isDead
            if (isDead) {
                deaths++
                restart()
            } else {
                rig.world.dieAt = Int.MAX_VALUE
            }
            // Everything can be read again, and the next start sees to what was left.
            val wasHidden = show()
            if (wasHidden) restart()
            check(want, "seed $seed, step $step", isFirst, saidBefore, isDead)
        }

        private fun check(
            want: AlertWant,
            at: String,
            isFirst: Boolean,
            saidBefore: Int,
            isDead: Boolean,
        ) {
            val row = want.key as AlertKey.Row
            want.text?.let { text ->
                val handed = handed(text)
                assertTrue("$at: handed over ${handed.size} times", handed.size <= 1)
                handed.forEach {
                    assertEquals("$at: to another", sender(row.ref.id, row.arrivedMs), it.address)
                }
                val new = rig.said.drop(saidBefore)
                if (handed.isNotEmpty()) {
                    assertTrue("$at: sent and told as lost, hidden or dead=$isDead", Said.LOST !in new)
                }
                val isTold = new.isNotEmpty()
                when {
                    handed.isNotEmpty() -> sent++
                    isTold -> told++
                    isFirst && isDead && !rig.isKept(text) -> unnoted++
                    isFirst -> assertTrue("$at: neither sent nor told", rig.isInDoubt(text))
                }
            }
            val rows =
                runBlocking {
                    val refs = (1L..MESSAGES).map { MessageRef(MessageKind.SMS, it) }
                    (rig.incoming.read(refs) as StoreAnswer.Rows).value
                }
            rows.filter { it.isRead }.forEach {
                assertTrue("$at: ${it.ref.id} touched", it.ref.id to it.dateMs in named)
            }
        }

        override fun close() = rig.close()
    }

    @Test
    fun noAnswerIsSentTwiceOrLostWithoutAWordAndNoOtherMessageIsTouched() {
        var sent = 0
        var told = 0
        var unnoted = 0
        var deaths = 0
        repeat(RUNS) { seed ->
            Run(seed).use { run ->
                repeat(STEPS) { run.step(it) }
                sent += run.sent
                told += run.told
                unnoted += run.unnoted
                deaths += run.deaths
            }
        }
        // The runs reach what they are to reach, and the one way out of the second law stays rare.
        assertTrue("sent $sent, told $told, unnoted $unnoted, deaths $deaths", sent > 100 && told > 100 && deaths > 50)
        assertTrue("unnoted $unnoted of $deaths deaths", unnoted * 3 < deaths)
    }
}
