package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.FakeAlertClock
import com.itoolverse.sabsorted.messaging.fake.FakeSeenMarks
import com.itoolverse.sabsorted.messaging.fake.FakeShownAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeSummaryFile
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.rowKey
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

private const val SEEDS = 200
private const val CALLERS = 4
private const val CALLS = 12
private const val IDS = 30L
private const val LIMIT = 10

/** Callers on their own threads, the worker on its own: every answer comes once, and the worker comes to rest. */
class PosterStressTest {
    /** The made-up phone, one call at a time. */
    private class Phone {
        val clock = FakeAlertClock()
        private val android = FakeShownAlerts(clock, limit = LIMIT)
        private val marks = FakeSeenMarks()
        private val file = FakeSummaryFile()

        val port =
            object : ShownAlerts {
                override fun allowed(posting: Posting) = synchronized(android) { android.allowed(posting) }

                override fun post(posting: Posting) = synchronized(android) { android.post(posting) }

                override fun cancel(tag: String) = synchronized(android) { android.cancel(tag) }

                override fun list() = synchronized(android) { android.list() }
            }
        val seen = SeenMarks { key, seen -> synchronized(marks) { marks.set(key, seen) } }
        val summary =
            object : SummaryFile {
                override fun read() = synchronized(file) { file.read() }

                override fun write(state: SummaryState) = synchronized(file) { file.write(state) }
            }
    }

    private fun call(
        poster: CheckedPoster,
        random: Random,
        done: () -> (AlertEnd) -> Unit,
    ) {
        val id = random.nextLong(1, IDS)
        val chat = if (id % 3 == 0L) "made-up ${id % 2}" else null
        val made = alert(id, isCode = random.nextInt(3) == 0, chat = chat)
        when (random.nextInt(8)) {
            0, 1 -> poster.post(made, done())
            2 -> poster.postMissed(made, done())
            3 -> poster.count(listOf(rowKey(id) to id, rowKey(id + 1) to id + 1), done())
            4 -> poster.update(made)
            5 -> poster.remove(made.key)
            6 -> poster.dismissed(if (random.nextBoolean()) SUMMARY_TAG else made.key.tag)
            else -> poster.problem(AlertKey.Problem(ProblemKind.UNSENT, id), null)
        }
    }

    /** What went wrong with [seed], null when nothing did. */
    private fun play(seed: Int): String? {
        val phone = Phone()
        val failures = ConcurrentLinkedQueue<Throwable>()
        val executor =
            Executors.newSingleThreadExecutor { work ->
                Thread(work).also { it.setUncaughtExceptionHandler { _, error -> failures.add(error) } }
            }
        val poster =
            CheckedPoster(phone.port, phone.seen, phone.summary, { "group$it" }, phone.clock, executor, LIMIT)
        val answers = ConcurrentLinkedQueue<AtomicInteger>()
        val done = {
            val told = AtomicInteger()
            answers.add(told)
            val answer: (AlertEnd) -> Unit = { told.incrementAndGet() }
            answer
        }
        val callers =
            List(CALLERS) { caller ->
                val random = Random(seed * CALLERS + caller)
                thread { repeat(CALLS) { call(poster, random, done) } }
            }
        callers.forEach { it.join() }
        val isAtRest = runCatching { executor.submit {}.get(2, TimeUnit.SECONDS) }.isSuccess
        executor.shutdownNow()
        val wrong = answers.count { it.get() != 1 }
        return "seed $seed: at rest $isAtRest, $wrong answers not given once, $failures"
            .takeIf { !isAtRest || wrong > 0 || failures.isNotEmpty() }
    }

    @Test
    fun everyCallIsAnsweredOnceAndTheWorkerComesToRest() {
        val wrong =
            (0 until SEEDS)
                .asSequence()
                .mapNotNull(::play)
                .take(3)
                .toList()

        assertEquals(emptyList<String>(), wrong)
    }
}
