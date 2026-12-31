package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.send.BoxText
import com.itoolverse.sabsorted.messaging.send.SaveEnd
import com.itoolverse.sabsorted.messaging.send.SendStart
import com.itoolverse.sabsorted.messaging.send.ShownDraft
import com.itoolverse.sabsorted.messaging.send.boxRead
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** A box that was restored after the process ended: what it says it has seen is from another process. */
class PictureRestartTest {
    private val phone = PictureWorld()
    private val drafts get() = phone.world.sender.drafts

    private fun save(
        body: String,
        shown: ShownDraft?,
    ) = runBlocking { drafts.save(BoxText(GROUP, listOf(ASHA, RAVI), body, shown?.seen ?: 0), drafts.boxRead()) }

    private fun typed() = save("typed", null).draft!!

    private fun share() =
        runBlocking { drafts.appendFromOutside(GROUP, listOf(ASHA, RAVI), "shared", "made-up hand-in") }

    @Test
    fun aSaveWritesNothingOverWhatWasSharedSince() =
        phone.use {
            val before = typed()
            phone.restart()
            share()

            val answer = save("typed more", before)

            assertEquals(SaveEnd.OUTDATED, answer.end)
            assertEquals("typed\nshared", answer.draft?.body)
            assertEquals("typed\nshared", phone.draftRow()?.body)
            // With the seen of the answer it saves again.
            assertEquals(SaveEnd.SAVED, save("typed\nshared\ntyped more", answer.draft).end)
        }

    @Test
    fun aSaveDoesNotPutSentTextBack() =
        phone.use {
            phone.attach()
            val before = typed()
            phone.send()
            phone.restart()

            assertEquals(SaveEnd.OUTDATED, save("typed", before).end)

            assertNull(phone.draftRow())
        }

    @Test
    fun aTapSendsNothingAndNoFileThatWasNeverShown() =
        phone.use {
            val before = typed()
            phone.restart()
            phone.attach()

            assertEquals(PictureStart.DraftChanged, phone.send(seen = before.seen))
            val sms =
                runBlocking {
                    phone.world.sender.fromBox(
                        GROUP,
                        listOf(ASHA),
                        1,
                        before.seen,
                        drafts.boxRead(),
                        phone.world.sender.leaves(),
                    )
                }

            assertEquals(SendStart.DraftChanged, sms)
            assertTrue(phone.given.isEmpty())
        }

    @Test
    fun alsoWhereNothingChangedSince() =
        phone.use {
            phone.attach()
            val before = typed()
            phone.restart()

            assertEquals(PictureStart.DraftChanged, phone.send(seen = before.seen))
        }

    @Test
    fun theNumbersOfTwoProcessesAreFarApart() =
        phone.use {
            val before = drafts.boxRead()
            phone.restart()

            assertTrue(abs(drafts.boxRead() - before) > 1_000_000)
        }
}
