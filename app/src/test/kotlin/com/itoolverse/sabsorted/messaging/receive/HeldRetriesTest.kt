package com.itoolverse.sabsorted.messaging.receive

import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.data.sync.UniqueWork
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.TimeUnit

private const val MINUTE = 60_000L

/** When held messages are tried next: after 1, 5, 15 and 60 minutes, then every 6 hours. */
class HeldRetriesTest : UniqueWork {
    private class Asked(
        val name: String,
        val policy: ExistingWorkPolicy,
        val request: OneTimeWorkRequest,
    )

    private val asked = mutableListOf<Asked>()
    private val cancelled = mutableListOf<String>()
    private var since: Long? = NOW
    private var clock = NOW
    private val retries = HeldRetries({ since }, this) { clock }

    override fun enqueue(
        name: String,
        policy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    ) {
        asked.add(Asked(name, policy, request))
    }

    override fun cancel(name: String) {
        cancelled.add(name)
    }

    private fun delays() = asked.map { TimeUnit.MILLISECONDS.toMinutes(it.request.workSpec.initialDelay) }

    @Test
    fun theDelayGrowsAsTheMessageWaits() {
        retries.now()
        var at = 0L
        repeat(5) {
            at += delays().last()
            clock = NOW + at * MINUTE
            retries.fromWorker()
        }

        assertEquals(listOf<Long>(1, 5, 15, 60, 360, 360), delays())
    }

    @Test
    fun oneJobByNameWithNothingPutIntoIt() {
        retries.now()
        retries.fromWorker()

        assertEquals(listOf("held-messages", "held-messages"), asked.map { it.name })
        // The worker's own request follows the run it is made in; any other takes the place of what waits.
        assertEquals(listOf(ExistingWorkPolicy.REPLACE, ExistingWorkPolicy.APPEND_OR_REPLACE), asked.map { it.policy })
        assertEquals(listOf(Data.EMPTY, Data.EMPTY), asked.map { it.request.workSpec.input })
    }

    @Test
    fun noJobIsLeftWhenNothingIsHeld() {
        since = null

        retries.now()
        retries.fromWorker()

        assertEquals(0, asked.size)
        // The worker does not cancel the run it is in.
        assertEquals(listOf("held-messages"), cancelled)
    }
}
