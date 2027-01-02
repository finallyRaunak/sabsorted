// What a restore says it did: how many of the file's messages were added, were on the phone already, were
// refused by the store and were passed over, also after the app ended part of the way.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private const val TOO_LONG = 500_001

// Every database step is too slow for one class.
private const val DATABASE_STRIDE = 7

class RestoreResultTest {
    @get:Rule
    internal val world = RestoreWorld()

    private suspend fun RestoreWorld.told() =
        engine.progress.first().let { listOf(it.added, it.alreadyHere, it.refused, it.skipped) }

    // The first message of the file, and one the file does not have.
    private fun RestoreWorld.onePresent() {
        sync.store.add(storedSms(1, body = "Made-up message 1", dateMs = TIME + 1_000))
        sync.store.add(storedSms(2, body = "Made-up other", dateMs = TIME + 2_000))
    }

    @Test
    fun theFirstLookCountsOnlyTheFilesOwnMessagesOnThePhone() =
        world.run {
            onePresent()
            file(sms(1), sms(3))

            val counts = counts()

            assertEquals(listOf(2, 1, 1), listOf(counts.inFile, counts.onPhone, counts.toAdd))
        }

    @Test
    fun aFileOfMessagesThatAreAllHereSaysSo() =
        world.run {
            onePresent()
            file(sms(1))

            restore()

            assertEquals(listOf(0, 1, 0, 0), told())
        }

    @Test
    fun eachKindIsToldByItself() =
        world.run {
            onePresent()
            file(sms(1), sms(2), sms(3), sms(4, body = "Made-up bad"), sms(5, body = "a".repeat(TOO_LONG)))
            adding.badWord = "bad"

            restore()

            assertEquals(listOf(2, 1, 1, 1), told())
            assertEquals(3, engine.progress.first().toAdd)
            assertEquals(4, messages().size)
        }

    @Test
    fun ofTwinsThoseThatWereHereAreNotCalledAdded() =
        world.run {
            onePresent()
            val twin = sms(1)
            file(twin, sms(2, body = twin.body, date = TIME + 1_000), sms(3, body = twin.body, date = TIME + 1_000))

            restore()

            assertEquals(listOf(2, 1, 0, 0), told())
        }

    @Test
    fun anInsertWhoseCountWasNeverSavedIsStillCalledAdded() =
        world.run {
            file(sms(1))
            check(engine.begin(look(), withSettings = false))
            adding.dieAt = adding.steps + 2
            runCatching { engine.goOn() }
            adding.dieAt = Int.MAX_VALUE
            restart()

            engine.goOn()

            assertEquals(1, messages().size)
            assertEquals(listOf(1, 0, 0, 0), told())
        }

    @Test
    fun aRunThatEndsAgainStillSaysWhatTheOneBeforeItAdded() =
        world.run {
            file(sms(1), mms(2, listOf(text(0, "Made-up words"))))
            check(engine.begin(look(), withSettings = false))
            repeat(2) { run ->
                // The first ends once the SMS is written, the second before the picture is.
                adding.dieAt = adding.steps + 2 - run
                runCatching { engine.goOn() }
                adding.dieAt = Int.MAX_VALUE
                if (run == 0) restart()
            }

            assertEquals(1, messages().size)
            assertEquals(listOf(1, 0), listOf(lastState().added, lastState().alreadyHere))
            assertEquals(1, engine.progress.first().added)
        }

    // One that was here is deleted after it was counted, and the next run ends before it adds anything.
    private suspend fun RestoreWorld.endedAfterOneHereIsDeleted() {
        sync.store.add(storedSms(1, body = "Made-up message 1", dateMs = TIME + 1_000))
        file(sms(1), sms(2), sms(3))
        check(engine.begin(look(), withSettings = false))
        repeat(2) { run ->
            if (run == 1) sync.store.remove(messages().single().ref)
            adding.dieAt = adding.steps + 1
            runCatching { engine.goOn() }
            adding.dieAt = Int.MAX_VALUE
            restart()
        }
    }

    @Test
    fun oneThatWasHereAndIsGoneDoesNotTakeTheCountBelowNothing() =
        world.run {
            endedAfterOneHereIsDeleted()

            assertEquals(listOf(0, 1), listOf(lastState().added, lastState().alreadyHere))
        }

    // It is added again, and is still told as one that was here: the two make up the file.
    @Test
    fun oneThatWasHereAndIsAddedAgainIsNotToldTwice() =
        world.run {
            endedAfterOneHereIsDeleted()

            engine.goOn()

            assertEquals(3, messages().size)
            assertEquals(listOf(2, 1, 0, 0), told())
            assertEquals(2, lastState().added)
        }

    // A picture message of the file with a part too large to have been kept.
    private fun cut(n: Int) =
        mms(
            n,
            listOf(text(0, "Made-up words $n"), FilePart(1, "video/mp4", null, null, 40_000_000L, leftOut = true)),
        )

    @Test
    fun aSecondRestoreAddsNothingAlsoWithCutPictures() =
        world.run {
            file(sms(1), cut(2), cut(3))
            restore()
            assertEquals(listOf(3, 0, 0, 0), told())

            restore()

            assertEquals(listOf(0, 3, 0, 0), told())
            assertEquals(3, messages().size)
        }

    @Test
    fun aCutPictureWhoseWholeMessageIsHereIsToldAsAlreadyHere() =
        world.run {
            sync.store.add(
                storedMms(
                    1,
                    dateMs = TIME + 2_000,
                    parts = listOf(textPart(0, "Made-up words 2"), filePart(1, shaOf(byteArrayOf(1)), "video/mp4")),
                ),
            )
            file(cut(2), cut(3))

            restore()

            assertEquals(listOf(1, 1, 0, 0), told())
        }

    private suspend fun RestoreWorld.mixed() {
        sync.reset()
        sync.store.clear()
        adding = FakeAddingStore(sync.store) { sync.phone.ready }
        restart()
        onePresent()
        file(sms(1), sms(3), mms(4, listOf(text(0, "Made-up words"))), sms(5, body = "Made-up bad"))
        adding.badWord = "bad"
        check(engine.begin(look(), withSettings = false))
    }

    // Returns false once the run got through before the end that was set.
    private suspend fun RestoreWorld.endedAt(
        at: String,
        set: () -> Unit,
        isEnded: () -> Boolean,
    ): Boolean {
        set()
        runCatching { engine.goOn() }
        val isCut = isEnded()
        adding.dieAt = Int.MAX_VALUE
        restart()
        val wasDone = state() == OperationState.DONE

        engine.goOn()

        val kept = lastState()
        assertEquals(at, listOf(2, 1), listOf(kept.added, kept.alreadyHere))
        if (!wasDone) assertEquals(at, listOf(2, 1, 1, 0), told())
        return isCut
    }

    @Test
    fun anEndAtAnyStepOfTheStoreChangesNoCount() =
        world.run {
            var at = 0
            do {
                mixed()
                at++
                var isEnded = false
                val isCut =
                    endedAt("store step $at", { adding.dieAt = adding.steps + at }) {
                        isEnded = adding.steps >= adding.dieAt
                        isEnded
                    }
            } while (isCut)
        }

    @Test
    fun anEndAtADatabaseStepChangesNoCount() =
        world.run {
            var at = 1
            do {
                mixed()
                val isCut =
                    endedAt("database step $at", { sync.driver.dieAt = sync.driver.steps + at }) { sync.driver.died }
                at += DATABASE_STRIDE
            } while (isCut)
        }
}
