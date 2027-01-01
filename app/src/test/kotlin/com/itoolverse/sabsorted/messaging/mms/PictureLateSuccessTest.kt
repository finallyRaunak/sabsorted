package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.PICTURE_UNCLEAR
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

private const val NO_ANSWER = PICTURE_UNCLEAR - 4
private const val SENT_BOX = 2L

/** Long enough for the result to be written and to wait for the send lock, which the retry holds. */
private const val LOCK_WAIT_MS = 500L

/** The success of the first try arrives when the repair of the damaged row was cut short. */
class PictureLateSuccessTest {
    @Test
    fun aSuccessBeforeRecoveryLosesNothing() = everyStep(isBeforeRecovery = true, isRefused = false)

    @Test
    fun aSuccessAfterRecoveryLosesNothing() = everyStep(isBeforeRecovery = false, isRefused = false)

    @Test
    fun aSuccessBeforeRecoveryAndARefusedRowLoseNothing() = everyStep(isBeforeRecovery = true, isRefused = true)

    @Test
    fun aSuccessAfterRecoveryAndARefusedRowLoseNothing() = everyStep(isBeforeRecovery = false, isRefused = true)

    private fun everyStep(
        isBeforeRecovery: Boolean,
        isRefused: Boolean,
    ) {
        val wrong = mutableListOf<String>()
        var step = 1
        var isDead = true
        while (isDead) {
            PictureWorld().use { phone ->
                isDead = dieAt(phone, step, isBeforeRecovery, isRefused)
                problemOf(phone)?.let { wrong += "$step: $it" }
            }
            step++
        }
        assertTrue("only $step places to die", step > 5)
        assertEquals("of ${step - 1} steps", emptyList<String>(), wrong)
    }

    private fun dieAt(
        phone: PictureWorld,
        step: Int,
        isBeforeRecovery: Boolean,
        isRefused: Boolean,
    ): Boolean {
        phone.draft("made up words")
        phone.attach()
        phone.send()
        phone.answer(0, NO_ANSWER)
        phone.android.change("DELETE FROM part WHERE mid=${phone.rows().single().first} AND ct='image/jpeg'")
        val send = phone.sends().single()
        if (isRefused) phone.tables.refusedMessages = 1
        phone.world.dieAt = phone.world.points + step
        val isDead =
            try {
                runBlocking { phone.sender.retry(send.id, null, send.attempt) }
                false
            } catch (ignored: Killed) {
                true
            }
        phone.world.dieAt = Int.MAX_VALUE
        if (isBeforeRecovery) {
            phone.restart(recovers = false)
            phone.answer(0, RESULT_ACCEPTED)
            phone.recover()
        } else {
            phone.restart()
            phone.answer(0, RESULT_ACCEPTED)
        }
        phone.restart()
        phone.restart()
        return isDead
    }

    private fun problemOf(phone: PictureWorld): String? {
        val send = phone.sends().singleOrNull() ?: return "the send is gone"
        val rows = phone.rows()
        val pictures = phone.android.query("SELECT _id FROM part WHERE ct='image/jpeg'").size
        return when {
            send.state != SendState.SENT -> "${send.state}"
            rows.size != 1 -> "${rows.size} rows"
            rows.single().second != SENT_BOX -> "box ${rows.single().second}"
            rows.single().first != send.providerId -> "row not recorded"
            pictures != 1 -> "$pictures pictures in the row"
            phone.fileNames().isNotEmpty() -> "files left ${phone.fileNames().size}"
            else -> null
        }
    }

    @Test
    fun theFilesAreKeptWhileTheRowCannotBeWritten() =
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.send()
            phone.android.change("DELETE FROM part WHERE mid=${phone.rows().single().first} AND ct='image/jpeg'")
            phone.refusesRows = true
            phone.answer(0, RESULT_ACCEPTED)
            val files = phone.fileNames()
            phone.restart()

            assertEquals(2, files.size)
            assertEquals(files, phone.fileNames())
            phone.refusesRows = false
            phone.restart()
            assertEquals(null, problemOf(phone))
        }

    @Test
    fun anEncodedMessageThatCannotBeReadStillHasItsRowMovedToSent() =
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.send()
            phone.files.failsReads = true

            phone.answer(0, RESULT_ACCEPTED)

            assertEquals(listOf(SENT_BOX), phone.boxes())
            assertEquals(2, phone.fileNames().size)
        }

    @Test
    fun aDamagedSentRowStaysUntilTheNewOneIsWritten() =
        PictureWorld().use { phone ->
            damagedThenSent(phone) { phone.tables.refusedMessages = 1 }

            assertEquals(1, phone.rows().size)
            phone.restart()
            phone.restart()
            assertEquals(null, problemOf(phone))
        }

    @Test
    fun aDamagedRowThatCannotBeRemovedIsNotJoinedByMoreAndTheFilesStay() =
        PictureWorld().use { phone ->
            damagedThenSent(phone) { phone.keepsRows = true }
            phone.restart()
            phone.restart()

            assertEquals(2, phone.rows().size)
            assertEquals(2, phone.fileNames().size)
            phone.keepsRows = false
            phone.restart()
            assertEquals(null, problemOf(phone))
        }

    @Test
    fun aSuccessThatIsStoredBeforeTheCommitStopsTheRetry() =
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.send()
            phone.answer(0, NO_ANSWER)
            var late: Thread? = null
            phone.atCutOffAsked = {
                phone.atCutOffAsked = {}
                val result = thread { phone.answer(0, RESULT_ACCEPTED) }
                result.join(LOCK_WAIT_MS)
                late = result
            }
            val send = phone.sends().single()

            runBlocking { phone.sender.retry(send.id, null, send.attempt) }

            assertEquals(1, phone.given.size)
            late?.join()
            assertEquals(SendState.SENT, phone.state())
        }

    // The result waits for the send lock, which the retry holds; its write has failed by then.
    @Test
    fun aSuccessThatArrivesBeforeTheCommitAndCannotBeWrittenStopsTheRetry() =
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.send()
            phone.answer(0, NO_ANSWER)
            var late: Job? = null
            phone.atCutOffAsked = {
                phone.atCutOffAsked = {}
                phone.world.failsDatabaseCall = { true }
                late =
                    CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
                        phone.world.sender.result(phone.given[0].address, RESULT_ACCEPTED, null)
                    }
                phone.world.failsDatabaseCall = { false }
            }
            val send = phone.sends().single()

            val start = runBlocking { phone.sender.retry(send.id, null, send.attempt) }

            assertEquals(PictureStart.NotSent(send.id), start)
            assertEquals(1, phone.given.size)
            runBlocking { checkNotNull(late).join() }
            assertEquals(SendState.SENT, phone.state())
        }

    private fun damagedThenSent(
        phone: PictureWorld,
        before: () -> Unit,
    ) {
        phone.draft("made up words")
        phone.attach()
        phone.send()
        phone.android.change("DELETE FROM part WHERE mid=${phone.rows().single().first} AND ct='image/jpeg'")
        before()
        phone.answer(0, RESULT_ACCEPTED)
    }

    @Test
    fun aFolderThatCannotBeListedReleasesNoFiles() =
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.send()
            phone.android.change("DELETE FROM part WHERE mid=${phone.rows().single().first} AND ct='image/jpeg'")
            phone.refusesRows = true
            phone.files.failsListing = true

            phone.answer(0, RESULT_ACCEPTED)

            phone.files.failsListing = false
            assertEquals(2, phone.fileNames().size)
        }
}
