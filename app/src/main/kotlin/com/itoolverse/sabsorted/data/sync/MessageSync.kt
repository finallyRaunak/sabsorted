// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/**
 * What wakes the keeping in step (DATA-13). One for the process. Calls for a pass that come while one runs
 * become one more run after it.
 */
class MessageSync(
    private val pass: LightPass,
    private val contacts: ContactChanges,
    private val arrivals: Arrivals,
    private val store: MessageStore,
    private val rebuild: Rebuild,
) {
    private val turn = Mutex()
    private val asked = AtomicLong()
    private val isContactsDue = AtomicBoolean()

    // Under [turn]: the calls answered by the last run, and what it came to.
    private var served = 0L
    private var last = PassEnd.CLEAN

    // Under [turn]: the id the check of the picture messages goes on after, and whether it missed any.
    private var picturesAfter = Long.MIN_VALUE
    private var isPictureMissed = false

    /** The app was opened or resumed, or the role regained: contacts too. */
    suspend fun onAppOpened(): PassEnd {
        isContactsDue.set(true)
        return inStep().also { sortStale(it) }
    }

    /** Another app, or Android, changed the store. */
    suspend fun onStoreChanged(): PassEnd = inStep().also { sortStale(it) }

    /** The pass alone, for a start of the app, which sorts stale rows as a step of its own. */
    internal suspend fun passAlone(): PassEnd = inStep()

    /**
     * Every picture message, once in a process (a pass asks only those that may have changed for their parties).
     * A page at a time, with passes and writers free in between; stopped, it goes on where it was. After a
     * failure it is all gone through again at the next call. Throws only when cancelled.
     */
    internal suspend fun checkPictures(): PassEnd {
        var end = PassEnd.CLEAN
        var isMore = true
        while (isMore) {
            coroutineContext.ensureActive()
            turn.withLock {
                val after = picturesAfter
                val (looked, upTo) = if (after == Long.MAX_VALUE) PassEnd.CLEAN to null else pass.checkPictures(after)
                end = end and looked
                if (looked != PassEnd.CLEAN) isPictureMissed = true
                if (upTo != null && looked != PassEnd.NO_ACCESS) picturesAfter = upTo
                isMore = upTo != null && upTo < Long.MAX_VALUE && looked != PassEnd.NO_ACCESS
                if (picturesAfter == Long.MAX_VALUE && isPictureMissed) {
                    picturesAfter = Long.MIN_VALUE
                    isPictureMissed = false
                }
            }
        }
        return end
    }

    // What the pass or the comparison marked is sorted now. Outside [turn], so that no pass waits for it.
    private suspend fun sortStale(end: PassEnd) {
        if (end != PassEnd.NO_ACCESS) rebuild.run()
    }

    /**
     * One message was received or sent, and is in the store. It does not wait for a pass. Call it after the
     * alert. Throws only when cancelled.
     */
    suspend fun onMessageStored(ref: MessageRef): PassEnd =
        guarded {
            when (val answer = store.read(listOf(ref))) {
                is StoreAnswer.Rows -> endOf(arrivals.write(answer.value))
                else -> endOf(answer)
            }
        }

    private suspend fun inStep(): PassEnd {
        val mine = asked.incrementAndGet()
        return turn.withLock {
            if (served < mine) {
                val upTo = asked.get()
                last = run()
                served = upTo
            }
            last
        }
    }

    private suspend fun run(): PassEnd {
        val contactsEnd = if (isContactsDue.getAndSet(false)) compareContacts() else PassEnd.CLEAN
        val passEnd = pass.run()
        return if (passEnd == PassEnd.CLEAN) contactsEnd else passEnd
    }

    // Contacts that fail do not stop the pass. Not compared, also when cancelled, they stay due.
    private suspend fun compareContacts(): PassEnd {
        var end = PassEnd.FAILED
        try {
            end =
                guarded {
                    contacts.run()
                    PassEnd.CLEAN
                }
        } finally {
            if (end != PassEnd.CLEAN) isContactsDue.set(true)
        }
        return end
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    private suspend fun guarded(work: suspend () -> PassEnd): PassEnd =
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            PassEnd.FAILED
        }
}
