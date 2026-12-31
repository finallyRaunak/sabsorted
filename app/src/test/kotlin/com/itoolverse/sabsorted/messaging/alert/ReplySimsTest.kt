package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SimAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private fun phone(sims: Int) = List(sims) { Sim(it + 1, it, "made up") }

class ReplySimsTest {
    private var sims = 2
    private val asked = mutableListOf<(SimAnswer) -> Unit>()
    private val updated = mutableListOf<NewAlert>()
    private var isShowing = true
    private val waits = ArrayDeque<() -> Unit>()
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val replySims =
        AskedReplySims(
            sims = { phone(sims) },
            ask = { _, answer -> asked.add(answer) },
            slotOf = { it + 10 },
            isShowing = { isShowing },
            update = { updated.add(it) },
            later = { ms, work -> if (ms < 1_000) waits.add(work) else timers.add(ms to work) },
        )

    @Test
    fun `with one SIM the answer is there, names that SIM to the answer alone, and no one is asked`() {
        sims = 1

        // No slot: the button does not name it.
        assertEquals(ReplySim.Direct(subId = 1), replySims.of(made()))
        assertEquals(0, asked.size)
    }

    @Test
    fun `with two the alert does not wait, and is updated when the SIM is known`() {
        val alert = made()

        assertEquals(ReplySim.NotYet, replySims.of(alert))
        asked.single()(SimAnswer.Use(1))

        assertEquals(listOf(alert), updated)
        assertEquals(ReplySim.Direct(1, 11), replySims.of(alert))
        assertEquals(1, asked.size)
    }

    @Test
    fun `an answer that changes no button updates nothing`() {
        replySims.of(made())
        asked.single()(SimAnswer.Ask)

        assertEquals(0, updated.size)
    }

    @Test
    fun `an alert is forgotten once its answer is delivered`() {
        replySims.of(made())
        asked.single()(SimAnswer.Use(1))
        replySims.of(made())

        assertEquals(false, replySims.isHolding(madeKey().tag))
    }

    @Test
    fun `a question not answered within a minute is given up`() {
        replySims.of(made())

        timers.single().also { assertEquals(60_000L, it.first) }.second()

        assertEquals(false, replySims.isHolding(madeKey().tag))
        asked.single()(SimAnswer.Use(1))
        assertEquals(0, updated.size)
    }

    @Test
    fun `one built after a question was given up asks again`() {
        replySims.of(made())
        timers.single().second()

        replySims.of(made())

        assertEquals(2, asked.size)
    }

    @Test
    fun `a minute that ends after the answer gives up nothing`() {
        replySims.of(made())
        asked.single()(SimAnswer.Use(1))
        timers.single().second()

        assertEquals(ReplySim.Direct(1, 11), replySims.of(made()))
        assertEquals(1, asked.size)
    }

    @Test
    fun `an alert that never shows is forgotten`() {
        isShowing = false
        replySims.of(made())
        asked.single()(SimAnswer.Use(1))
        while (waits.isNotEmpty()) waits.removeFirst()()

        assertEquals(false, replySims.isHolding(madeKey().tag))
    }

    @Test
    fun `a dismissed alert is forgotten and never updated`() {
        replySims.of(made())
        replySims.drop(madeKey().tag)

        assertEquals(false, replySims.isHolding(madeKey().tag))
    }

    // The newer one is posted with the answer by whoever built it, so the older must not go over it.
    @Test
    fun `an alert built after the answer is in cancels the delivery of an older one`() {
        lateinit var sims: AskedReplySims
        var answer: ((SimAnswer) -> Unit)? = null
        var built: ReplySim? = null
        sims =
            AskedReplySims(
                sims = { phone(2) },
                ask = { _, told -> answer = told },
                slotOf = { 1 },
                isShowing = { true.also { built = sims.of(made(body = "newer")) } },
                update = { updated.add(it) },
                later = { _, _ -> },
            )
        sims.of(made(body = "older"))

        answer!!(SimAnswer.Use(1))

        assertEquals(ReplySim.Direct(1, 1), built)
        assertEquals(0, updated.size)
    }

    @Test
    fun `the newest built while the answer is awaited is the one updated`() {
        replySims.of(made(body = "older"))
        val newer = made(body = "newer")
        replySims.of(newer)

        asked.single()(SimAnswer.Use(1))

        assertEquals(listOf(newer), updated)
    }

    @Test
    fun `none settled and a SIM that is gone open the chat`() {
        listOf(SimAnswer.Ask, SimAnswer.Gone).forEachIndexed { index, answer ->
            val alert = made(madeKey(index.toLong()))
            replySims.of(alert)
            asked.last()(answer)

            assertEquals(ReplySim.OpenChat, replySims.of(alert))
        }
    }

    @Test
    fun `an unknown number of SIMs is treated as two`() {
        sims = 0

        assertEquals(ReplySim.NotYet, replySims.of(made()))
    }

    @Test
    fun `the newest alert of the tag is the one updated`() {
        val first = made(body = "first")
        val second = made(body = "second")
        replySims.of(first)
        replySims.of(second)

        assertEquals(1, asked.size)
        asked.single()(SimAnswer.Use(1))
        assertEquals(listOf(second), updated)
    }

    @Test
    fun `an alert that lost its reply button is not updated with an old one`() {
        replySims.of(made())
        replySims.drop(madeKey().tag)
        asked.single()(SimAnswer.Use(1))

        assertEquals(emptyList<NewAlert>(), updated)
    }

    @Test
    fun `an answer before the alert is listed waits for it`() {
        isShowing = false
        replySims.of(made())
        asked.single()(SimAnswer.Use(1))
        assertEquals(0, updated.size)

        isShowing = true
        waits.removeFirst()()

        assertEquals(1, updated.size)
    }

    @Test
    fun `an alert that never shows is given up`() {
        isShowing = false
        replySims.of(made())
        asked.single()(SimAnswer.Use(1))

        var waited = 0
        while (waits.isNotEmpty() && waited < 100) {
            waits.removeFirst()()
            waited++
        }

        assertEquals(0, updated.size)
        assertEquals(0, waits.size)
    }

    @Test
    fun `an answer given at once is used at once, with no update of an alert still being built`() {
        val atOnce =
            AskedReplySims(
                { phone(2) },
                { _, answer -> answer(SimAnswer.Use(1)) },
                { 2 },
                { true },
                { updated.add(it) },
            ) { _, work -> work() }

        assertEquals(ReplySim.Direct(1, 2), atOnce.of(made()))
        assertEquals(0, updated.size)
    }

    @Test
    fun `a question that fails opens the chat`() {
        val failing =
            AskedReplySims(
                { phone(2) },
                { _, _ -> error("x") },
                { 2 },
                { true },
                { updated.add(it) },
            ) { _, work -> work() }

        assertEquals(ReplySim.OpenChat, failing.of(made()))
    }

    @Test
    fun aSimIsNamedAsThePhoneNamesIt() {
        val sims = listOf(Sim(subId = 7, slot = 0, name = null), Sim(subId = 9, slot = 1, name = null))

        assertEquals(listOf(1, 2, null), listOf(7, 9, 11).map { simNumberOf(sims, it) })
        assertNull(simNumberOf(null, 7))
    }
}
