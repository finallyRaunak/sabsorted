// A doubted message is read again without the lock, so that a new message never waits for a slow store.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.HitFilter
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val COUNT = 200L
private const val SLOW_MS = 500L
private const val SOON_MS = 50L
private const val LATCH_SECONDS = 5L
private const val MOST_READS = 5
private val WHOLE_READS = setOf("read", "readAt", "readInSecond")

class PageCheckTest {
    @get:Rule
    val world = SyncWorld()

    private val first = MessageRef(MessageKind.SMS, 1)

    private fun message(
        id: Long = 1,
        isRead: Boolean = false,
        threadId: Long? = 1,
    ) = storedSms(id = id, isRead = isRead, threadId = threadId)

    // Rows of another state than the messages of the page: each is doubted.
    private suspend fun readSinceWritten(): List<StoredMessage> {
        world.arrive(*(1..COUNT).map { message(it) }.toTypedArray())
        val now = (1..COUNT).map { message(it, isRead = true) }
        now.forEach { world.store.replace(it.ref, it) }
        return now
    }

    // Sorted again on the next write, so that something can happen while it is.
    private suspend fun toSortAgain() {
        world.derived.dao().updateRow(world.rowOf(first).withRuleVersion(0))
    }

    @Test
    fun theStoreIsNeverReadWholeWhileTheLockIsHeld() =
        runBlocking<Unit> {
            world.arrive(*(1..COUNT).map { message(it) }.toTypedArray())
            val page = (1..COUNT).map { message(it) }
            world.rows().forEach { world.derived.dao().updateRow(it.withRuleVersion(0)) }
            var changed = false
            world.beforeSort = {
                if (!changed) {
                    changed = true
                    page.forEach { one -> world.store.replace(one.ref, message(one.ref.id, isRead = true)) }
                    world.rows().forEach { world.derived.dao().updateState(it.rowId, it.box, true) }
                }
            }
            val underLock = mutableListOf<String>()
            world.store.onCall = { if (it in WHOLE_READS && world.lock.isHeld) underLock += it }

            assertEquals(WriteResult.WRITTEN, world.writer.write(page, Origin.REBUILD))

            assertEquals(emptyList<String>(), underLock)
            assertEquals(COUNT.toInt(), world.rows().count { it.isRead })
        }

    @Test
    fun anIncomingMessageWaitsForNoWholeRead() =
        runBlocking<Unit> {
            val page = readSinceWritten()
            val reading = CountDownLatch(1)
            world.store.onCall = {
                if (it == "read") {
                    reading.countDown()
                    Thread.sleep(SLOW_MS)
                }
            }

            val write = async(Dispatchers.Default) { world.writer.write(page, Origin.REBUILD) }
            assertTrue(reading.await(LATCH_SECONDS, TimeUnit.SECONDS))
            val asked = System.nanoTime()
            val waited = world.lock.withLock { TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked) }

            assertTrue("waited $waited ms", waited < SOON_MS)
            assertEquals(WriteResult.WRITTEN, write.await())
        }

    @Test
    fun aRowWrittenBetweenTheReadAndTheLockIsLookedAtAgain() =
        runBlocking<Unit> {
            world.arrive(message())
            world.store.replace(first, message(threadId = 2))
            val page = listOf(message(threadId = 2))
            var reads = 0
            world.store.afterRead = {
                if (++reads == 1) {
                    world.store.replace(first, message(threadId = 3))
                    world.derived.dao().updateThread(world.rowOf(first).rowId, 3)
                }
            }

            assertEquals(WriteResult.WRITTEN, world.writer.write(page, Origin.REBUILD))

            assertEquals(3L, world.rowOf(first).threadId)
            assertEquals(2, reads)
        }

    @Test
    fun endlessChangesEndAsFailed() =
        runBlocking<Unit> {
            world.arrive(message())
            world.store.replace(first, message(threadId = 2))
            val page = listOf(message(threadId = 2))
            var thread = 2L
            var reads = 0
            world.store.afterRead = {
                reads++
                thread++
                world.store.replace(first, message(threadId = thread))
                world.derived.dao().updateThread(world.rowOf(first).rowId, thread)
            }

            assertEquals(WriteResult.FAILED, world.writer.write(page, Origin.REBUILD))

            assertEquals(MOST_READS, reads)
            assertEquals(thread, world.rowOf(first).threadId)
        }

    @Test
    fun `a row that went while the page waited is written with its words`() =
        runBlocking<Unit> {
            world.arrive(message())
            toSortAgain()
            val page = listOf(message(isRead = true))
            world.store.replace(first, page.single())
            var reads = 0
            world.store.afterRead = {
                if (++reads == 1) world.derived.dao().deleteRows(listOf(world.rowOf(first).rowId))
            }

            assertEquals(WriteResult.WRITTEN, world.writer.write(page, Origin.REBUILD))

            val found = world.derived.search().hits(HitFilter("test"), 2)
            assertEquals(listOf(world.rowOf(first).rowId), found.map { it.rowId })
        }
}
