package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.codes
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val APART_MS = 250L

class LockWatchTest {
    private val pool = Executors.newSingleThreadExecutor()

    @After
    fun close() {
        pool.shutdownNow()
    }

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
    fun `every one of thirty nine that show is updated`() {
        (1L..39L).forEach(::shown)

        watch.changed()
        runAll()

        assertEquals((39L downTo 1L).toList(), ids())
    }

    @Test
    fun `beyond fifty one that no longer shows is forgotten before the oldest that does`() {
        (1L..50L).forEach(::shown)
        showing.remove(madeKey(10).tag)

        shown(51)
        runAll()
        showing.add(madeKey(10).tag)
        watch.changed()
        runAll()

        assertEquals((51L downTo 1L).filter { it != 10L }, ids())
    }

    @Test
    fun `no more than fifty are kept`() {
        (1L..60L).forEach(::shown)
        runAll()

        watch.changed()
        runAll()

        assertEquals((60L downTo 11L).toList(), ids())
    }

    // It is told of on the thread that is about to post the alert, a code's too.
    @Test
    fun `noting an alert asks Android nothing`() {
        var asked = 0
        val counting = LockWatch({ true.also { asked++ } }, {}) { _, _ -> }

        (1L..60L).forEach { counting.note(made(madeKey(it))) }

        assertEquals(0, asked)
    }

    @Test
    fun `codes are changed first`() {
        watch.note(made(madeKey(1), codes = codes("482913")).also { showing.add(it.key.tag) })
        shown(2)
        shown(3)

        watch.changed()
        runAll()

        assertEquals(listOf(1L, 3L, 2L), ids())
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
    fun `changes told from two threads at once keep one pace`() {
        repeat(3_000) {
            val scheduled = AtomicInteger()
            val both = CyclicBarrier(2)
            val raced = LockWatch({ true }, {}) { _, _ -> scheduled.incrementAndGet() }
            raced.note(made(madeKey(1)))
            raced.note(made(madeKey(2)))

            val other = pool.submit { both.await().also { raced.changed() } }
            both.await()
            raced.changed()
            other.get()

            assertEquals(1, scheduled.get())
        }
    }

    @Test
    fun `an alert noted again while it is being looked for is kept`() {
        lateinit var watched: LockWatch
        var isListed = false
        val seen = mutableListOf<NewAlert>()
        val newer = made(madeKey(1), body = "newer")
        var looks = 0
        watched =
            LockWatch(
                { isListed.also { if (++looks == 2) watched.note(newer) } },
                { seen.add(it) },
            ) { _, work -> work() }
        watched.note(made(madeKey(1), body = "older"))
        watched.changed()
        isListed = true

        watched.changed()

        assertEquals(listOf(newer), seen)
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
