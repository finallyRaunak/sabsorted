// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// When an observer that got nothing tries again: never by itself, and never because another observer did.

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.user.SenderList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

private const val QUERY = "SELECT sender_key FROM sender_rule"
private const val SETTLE_MS = 700L

class ObserverRetryTest {
    @get:Rule val app = KeeperFixture()

    private val tries = AtomicInteger()

    /** The first [failures] runs of the observed query fail with [code]. */
    private fun keeper(
        code: Int,
        failures: Int = Int.MAX_VALUE,
    ) = app.start(
        driver =
            HookedDriver(
                onStep = { if (it.startsWith(QUERY) && tries.incrementAndGet() <= failures) throw sqliteError(code) },
            ),
    )

    private fun DatabaseKeeper.blocked() = observeUser { it.dao().observeList(SenderList.BLOCKED) }

    @Test
    fun twoObserversOfAQueryThatAlwaysMeetsDamageEndQuietly() =
        runBlocking {
            app.fill()
            val keeper = keeper(11)
            val jobs = List(2) { launch(Dispatchers.Default) { keeper.blocked().collect {} } }

            delay(SETTLE_MS)
            val folders = app.setAside().size
            val tried = tries.get()
            delay(SETTLE_MS)

            assertEquals("folders still growing", folders, app.setAside().size)
            assertEquals("still trying", tried, tries.get())
            assertTrue("$folders folders", folders in 1..4)
            assertTrue("$tried tries", tried in 1..8)
            jobs.forEach { it.cancelAndJoin() }
        }

    @Test
    fun aPassingErrorIsFollowedByValuesAfterTheNextSuccessfulUse() =
        runBlocking {
            val keeper = keeper(13, failures = 1)
            keeper.user { it.dao().info() }
            val seen = Channel<List<String>?>(Channel.UNLIMITED)
            val job = launch(Dispatchers.Default) { keeper.blocked().collect(seen::send) }
            assertNull(withTimeout(3_000) { seen.receive() })
            delay(SETTLE_MS)
            assertEquals("tried again by itself", 1, tries.get())

            keeper.user { it.dao().info() }

            assertEquals(emptyList<String>(), withTimeout(3_000) { seen.receive() })
            job.cancelAndJoin()
        }

    @Test
    fun aQueryThatAlwaysFailsIsTriedOncePerSuccessfulUse() =
        runBlocking {
            val keeper = keeper(13)
            keeper.user { it.dao().info() }
            val jobs = List(2) { launch(Dispatchers.Default) { keeper.blocked().collect {} } }
            delay(SETTLE_MS)
            assertEquals(2, tries.get())

            repeat(3) {
                keeper.user { it.dao().info() }
                delay(SETTLE_MS / 3)
            }

            assertEquals(8, tries.get())
            jobs.forEach { it.cancelAndJoin() }
        }
}
