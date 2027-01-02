package com.itoolverse.sabsorted.messaging.mms

import androidx.work.ExistingWorkPolicy
import androidx.work.ExistingWorkPolicy.REPLACE
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.data.user.DownloadState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

private const val SECOND_PLACE = "http://mmsc.invalid/2"
private const val SECOND = 1_000L

/** What one run of the job plans, and what a download that cannot go on costs. */
class DownloadJobTest {
    private val world = DownloadWorld()

    @After
    fun close() = world.close()

    private fun minutes(of: Int) {
        world.now += of * MINUTE
        world.port.elapsed += of * MINUTE
    }

    private fun twoNotices() {
        world.notice("T1")
        world.notice("T2", location = SECOND_PLACE)
    }

    private fun planned(run: () -> Unit): List<ExistingWorkPolicy> {
        world.work.policies.clear()
        run()
        return world.work.policies.toList()
    }

    @Test
    fun aRunWithTwoNoticesPlansOnce() {
        twoNotices()

        assertEquals(listOf(ExistingWorkPolicy.APPEND_OR_REPLACE), planned { world.job() })
        assertEquals(2, world.port.fetches.size)
    }

    @Test
    fun aClockSetBackDoesNotMakeAFailedFetchWaitForTheOldTime() {
        world.notice("T1")
        world.job()
        world.answer(null, isSent = false)
        val before = world.port.fetches.size
        world.now -= 40 * 24 * 60 * MINUTE

        world.recover()

        assertEquals(before + 1, world.port.fetches.size)
        // The look for a lost result, and not the old time.
        val waits = checkNotNull(world.work.request).workSpec.initialDelay
        assertTrue("planned after $waits ms", waits <= 11 * MINUTE)
    }

    @Test
    fun aRunThatFindsLostResultsPlansOnce() {
        twoNotices()
        world.job()
        minutes(11)

        assertEquals(listOf(ExistingWorkPolicy.APPEND_OR_REPLACE), planned { world.job() })
        assertEquals(4, world.port.fetches.size)
    }

    @Test
    fun aJobThatDiesAnywhereHasNeitherCancelledNorReplacedItself() {
        var point = 0
        do {
            point++
            val isDead =
                DownloadWorld().use {
                    it.notice("T1")
                    it.notice("T2", location = SECOND_PLACE)
                    it.dieAt = it.points + point
                    val dead = runCatching { it.job() }.isFailure
                    assertEquals("at $point", 0, it.work.cancels)
                    val own =
                        it.work.asked
                            .map { asked -> asked.first }
                            .zip(it.work.policies)
                            .filter { (name, _) -> name == PICTURE_WORK }
                    assertEquals("at $point", emptyList<Any>(), own.filter { (_, policy) -> policy == REPLACE })
                    it.restart()
                    it.job()
                    assertNotNull("nothing planned after a death at $point", it.work.request)
                    dead
                }
        } while (isDead)
    }

    @Test
    fun aDownloadThatFailsStopsNeitherTheOthersNorThePlan() {
        world.notice("T1", subId = 2)
        world.notice("T2", location = SECOND_PLACE)
        world.port.roamingThrowsFor = 2

        world.job()

        assertEquals(listOf(SECOND_PLACE), world.port.fetches.map { it.location })
        assertNotNull(world.work.request)
    }

    @Test
    fun anErrorGoesOnAfterThePlan() {
        twoNotices()
        world.port.fetchError = AssertionError("made up")

        assertThrows(AssertionError::class.java) { world.recover() }

        assertNotNull(world.work.request)
    }

    private fun needsNetwork(job: OneTimeWorkRequest) =
        job.workSpec.constraints.requiredNetworkType == NetworkType.CONNECTED

    /** The jobs that run without a network. */
    private fun offline() =
        world.work.pending.values
            .filterNot(::needsNetwork)

    // One message stored with its acknowledgement still to go, then one that the store does not take.
    private fun anAnswerAndAWriteToDo(between: () -> Unit) {
        world.fetch(world.notice("T1"))
        world.answer(textMessage("Hello"))
        between()
        world.fetch(world.notice("T2", location = SECOND_PLACE))
        world.tables.refusedMessages = 1
        world.answer(textMessage("Again"))
    }

    @Test
    fun aMessageToBeStoredDoesNotWaitForTheNetworkThatAnEarlierAnswerNeeds() {
        anAnswerAndAWriteToDo { world.now += SECOND }

        assertEquals(true, needsNetwork(world.work.pending.getValue(PICTURE_WORK)))
        assertEquals(false, needsNetwork(world.work.pending.getValue(PICTURE_LOCAL_WORK)))
        assertEquals(TimeUnit.MINUTES.toMillis(1), offline().single().workSpec.initialDelay)
        minutes(2)
        world.work.policies.clear()
        world.job(PICTURE_LOCAL_WORK)

        assertEquals(2, world.inbox().size)
        assertEquals(2, world.port.fetches.size)
        assertEquals(0, world.work.cancels)
    }

    @Test
    fun anAnswerDueAfterAMessageToBeStoredIsPlannedForWhenThereIsANetwork() {
        world.fetch(world.notice("T2", location = SECOND_PLACE))
        world.tables.refusedMessages = 1
        world.answer(textMessage("Again"))
        world.now += SECOND
        world.fetch(world.notice("T1"))
        world.answer(textMessage("Hello"))

        assertEquals(
            listOf(false),
            world.work.pending.values
                .map(::needsNetwork),
        )
        minutes(2)
        world.job()

        assertEquals(2, world.inbox().size)
        assertEquals(2, world.port.fetches.size)
        assertEquals(true, needsNetwork(world.work.pending.getValue(PICTURE_WORK)))
    }

    @Test
    fun aRunOfEitherJobFollowsItselfAndReplacesTheOther() {
        anAnswerAndAWriteToDo { world.now += SECOND }
        world.tables.refusedMessages = 9
        world.now += 30 * SECOND
        world.work.policies.clear()

        world.job(PICTURE_LOCAL_WORK)

        val asked =
            world.work.asked
                .takeLast(2)
                .map { it.first }
        val ofLocal = PICTURE_LOCAL_WORK to ExistingWorkPolicy.APPEND_OR_REPLACE
        assertEquals(listOf(ofLocal, PICTURE_WORK to REPLACE), asked.zip(world.work.policies))
    }

    // Offline each try would fail and make the next one wait longer, long after the network is back.
    @Test
    fun aRunWithoutANetworkFetchesAndAnswersNothing() {
        world.fetch(world.notice("T1"))
        world.answer(textMessage("Hello"))
        val answered = world.port.answers.size
        world.choices = null
        world.fetch(world.notice("T2", location = SECOND_PLACE))
        world.choices = DownloadChoices(isAutomatic = true, isAllowedRoaming = false)
        minutes(2)
        val before = world.rows().map { it.operationId to it.state }.toSet()
        val tries = operations()

        world.job(PICTURE_LOCAL_WORK)

        assertEquals(1, world.port.fetches.size)
        assertEquals(answered, world.port.answers.size)
        assertEquals(before, world.rows().map { it.operationId to it.state }.toSet())
        assertEquals(tries, operations())
        assertEquals(true, needsNetwork(world.work.pending.getValue(PICTURE_WORK)))
    }

    private fun operations() =
        runBlocking { world.rows().map { world.dao.operation(it.operationId) } }
            .map { it?.attempts to it?.nextTryAt }

    // The first job too, where what is due first needs no network.
    @Test
    fun everyJobWithoutANetworkConditionIsToldSo() {
        anAnswerAndAWriteToDo { world.now += SECOND }
        world.now += SECOND
        world.fetch(world.notice("T3", location = "http://mmsc.invalid/3"))

        world.work.asked.forEach { (_, job) ->
            assertEquals(!needsNetwork(job), LOCAL_ONLY in job.tags)
        }
    }

    private fun assertDelaysGrow(from: Int = 0) {
        listOf(1L, 5L, 15L, 60L, 360L).drop(from).take(4).forEach { delay ->
            world.job()
            assertEquals(TimeUnit.MINUTES.toMillis(delay), world.work.delayMs)
            minutes(delay.toInt())
        }
    }

    @Test
    fun anUnfinishedDeleteIsNotAskedAboutEachMinute() {
        val notice = world.notice()
        world.fetch(notice)
        world.deleting = setOf(notice.id)
        minutes(11)

        assertDelaysGrow()
    }

    @Test
    fun aStoreThatGivesNoAnswerIsNotAskedEachMinute() {
        world.fetch(world.notice())
        world.tables.refusedMessages = 1
        world.answer(textMessage("Hello"))
        world.tables.failsQueriesByTransaction = true
        minutes(1)

        // The refused write has had its first wait.
        assertDelaysGrow(from = 1)
        assertEquals(DownloadState.MMS_UNSAVED, world.row().state)
    }

    @Test
    fun aDraftThatCannotBeRemovedIsNotTriedEachMinute() {
        val notice = world.notice()
        world.fetch(notice)
        world.tables.refusedParts = 1
        world.tables.refusesDeletes = true
        world.answer(textMessage("Hello"))
        world.tables.delete("m_type=130", emptyList())
        world.tables.refusesDeletes = false
        world.tables.delete("_id=${notice.id}", emptyList())
        world.tables.refusesDeletes = true
        world.files.delete(
            world.port.fetches
                .single()
                .file,
        )
        minutes(1)

        // The refused write has had its first wait.
        assertDelaysGrow(from = 1)
    }

    @Test
    fun anAnswerThatCannotBeWrittenIsNotTriedEachMinute() {
        world.refusedFiles = "a"
        world.fetch(world.notice(expiresAtMs = null))
        world.answer(textMessage("Hello"))
        minutes(1)

        assertDelaysGrow()
    }
}
