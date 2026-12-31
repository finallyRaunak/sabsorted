package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import org.junit.Assert.assertEquals
import org.junit.Test

private const val APART_MS = 250L

class LockWatchTest {
    private val showing = mutableSetOf<String>()
    private val updated = mutableListOf<NewAlert>()
    private val waits = ArrayDeque<Pair<Long, () -> Unit>>()
    private val watch = LockWatch({ it.tag in showing }, { updated.add(it) }) { ms, work -> waits.add(ms to work) }

    private fun shown(id: Long) = made(madeKey(id)).also { watch.note(it) }.also { showing.add(it.key.tag) }

    private fun runAll(): List<Long> {
        val delays = mutableListOf<Long>()
        while (waits.isNotEmpty()) {
            val (ms, work) = waits.removeFirst()
            delays.add(ms)
            work()
        }
        return delays
    }

    private fun ids() = updated.map { (it.key as AlertKey.Row).ref.id }

    @Test
    fun `every showing alert is updated, newest first`() {
        (1L..3L).forEach(::shown)

        watch.changed()
        runAll()

        assertEquals(listOf(3L, 2L, 1L), ids())
    }

    @Test
    fun `no more than four a second`() {
        (1L..6L).forEach(::shown)

        watch.changed()
        val delays = runAll()

        assertEquals(6, updated.size)
        assertEquals(List(delays.size) { APART_MS }, delays)
        // One at once and one after each wait, with a last wait that keeps the pace for what comes next.
        assertEquals(6, delays.size)
    }

    @Test
    fun `the newest built of an alert is the one updated, in the place of the first`() {
        shown(1)
        shown(2)
        val again = made(madeKey(1), body = "newer")
        watch.note(again)

        watch.changed()
        runAll()

        assertEquals(listOf(2L, 1L), ids())
        assertEquals(again, updated.last())
    }

    @Test
    fun `no more than twenty five are kept`() {
        (1L..30L).forEach(::shown)

        watch.changed()
        runAll()

        assertEquals((30L downTo 6L).toList(), ids())
    }

    @Test
    fun `one that is gone is looked at once more and then dropped`() {
        shown(1)
        shown(2)
        showing.remove(madeKey(1).tag)

        watch.changed()
        runAll()
        showing.add(madeKey(1).tag)
        updated.clear()
        watch.changed()
        runAll()

        assertEquals(listOf(2L), ids())
    }

    @Test
    fun `one that was not yet listed at the first look is updated at the second`() {
        val alert = shown(1)
        showing.clear()

        watch.changed()
        showing.add(alert.key.tag)
        runAll()

        assertEquals(listOf(1L), ids())
    }

    @Test
    fun `a dismissed or read one is forgotten`() {
        shown(1)

        watch.forget(madeKey(1))
        watch.changed()
        runAll()

        assertEquals(0, updated.size)
    }

    @Test
    fun `a newer change takes the place of the one under way`() {
        (1L..3L).forEach(::shown)
        watch.changed()

        watch.changed()
        runAll()

        // The first had updated one before it was overtaken.
        assertEquals(listOf(3L, 3L, 2L, 1L), ids())
    }

    @Test
    fun `a last copy is left alone, as it looks the same either way`() {
        watch.note(made(AlertKey.LastCopy("x", 1), content = AlertContent.LAST_COPY))
        showing.add(AlertKey.LastCopy("x", 1).tag)

        watch.changed()
        runAll()

        assertEquals(0, updated.size)
    }

    @Test
    fun `an update that fails does not stop the rest`() {
        var failures = 0
        val failing = LockWatch({ true }, { failures++.also { error("x") } }) { _, work -> work() }
        failing.note(made(madeKey(1)))
        failing.note(made(madeKey(2)))

        failing.changed()

        assertEquals(2, failures)
    }
}
