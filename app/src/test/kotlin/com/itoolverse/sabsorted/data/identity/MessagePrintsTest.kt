// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.PictureNotice
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagePrintsTest {
    private val own = OwnNumbers(listOf("+915550000009"))
    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)

    private fun prints(message: StoredMessage) = printsOf(message, own)

    private fun assertSame(
        case: String,
        one: StoredMessage,
        other: StoredMessage,
    ) {
        assertTrue("$case: fingerprint", prints(one).fingerprint == prints(other).fingerprint)
        assertTrue("$case: exact print", prints(one).exact == prints(other).exact)
    }

    private fun assertOnlyExactDiffers(
        case: String,
        one: StoredMessage,
        other: StoredMessage,
    ) {
        assertTrue("$case: fingerprint", prints(one).fingerprint == prints(other).fingerprint)
        assertFalse("$case: exact print", prints(one).exact == prints(other).exact)
    }

    private fun assertBothDiffer(
        case: String,
        one: StoredMessage,
        other: StoredMessage,
    ) {
        assertFalse("$case: fingerprint", prints(one).fingerprint == prints(other).fingerprint)
        assertFalse("$case: exact print", prints(one).exact == prints(other).exact)
    }

    @Test
    fun aPrintIsSha256AsUnpaddedUrlSafeText() {
        val prints = prints(storedSms())
        val shape = Regex("[A-Za-z0-9_-]{43}")

        assertTrue(shape.matches(prints.fingerprint))
        assertTrue(shape.matches(prints.exact))
        assertEquals(1, PRINT_RECIPE)
    }

    // A change here means the recipe changed: PRINT_RECIPE has to change with it.
    @Test
    fun theRecipeGivesTheSamePrintsAsBefore() {
        val prints = prints(storedSms())

        assertEquals("RD1b6aRTp1gyv4zRVH1wdYC_pJ-Y4vO2NKPRRPEvcJo", prints.fingerprint)
        assertEquals("Zl12ll-21gNRiNYakyvrMRAFOvwn61bQsXCr0_MOubs", prints.exact)
        assertEquals("IVD535ocbjwV15XiPKFeajfUmQcrRqHMNS5oGsyoTVs", prints(storedMms()).exact)
    }

    @Test
    fun textCannotMoveFromOneFieldIntoTheNext() {
        assertBothDiffer(
            "moved boundary",
            storedSms(address = "ab", body = "c"),
            storedSms(address = "a", body = "bc"),
        )
    }

    @Test
    fun movingFromOutboxToSentChangesNeitherPrint() {
        assertSame("sent", storedSms(box = MessageBox.OUTBOX), storedSms(box = MessageBox.SENT))
        assertSame("failed", storedSms(box = MessageBox.OUTBOX), storedSms(box = MessageBox.FAILED))
    }

    @Test
    fun aReceivedAndASentMessageDiffer() {
        assertBothDiffer("direction", storedSms(box = MessageBox.INBOX), storedSms(box = MessageBox.SENT))
    }

    @Test
    fun oneMillisecondChangesOnlyTheExactPrint() {
        assertOnlyExactDiffers("1 ms", storedSms(), storedSms(dateMs = MADE_UP_TIME + 1))
        assertBothDiffer("1 s", storedSms(), storedSms(dateMs = MADE_UP_TIME + 1_000))
    }

    @Test
    fun aDroppedCountryCodeChangesOnlyTheExactPrint() {
        assertOnlyExactDiffers(
            "country code",
            storedSms(address = "+915550000001"),
            storedSms(address = "5550000001"),
        )
        assertOnlyExactDiffers("spacing", storedSms(address = "555 000-0001"), storedSms(address = "(555)0000001"))
    }

    @Test
    fun aNameWithLettersIsComparedTrimmedAndUpperCasedInTheFingerprint() {
        assertOnlyExactDiffers("case", storedSms(address = "DemoCo"), storedSms(address = " DEMOCO "))
    }

    @Test
    fun readStateSimThreadAndDateSentChangeNeitherPrint() {
        assertSame("read", storedSms(), storedSms(isRead = true))
        assertSame("sim", storedSms(), storedSms(subId = 3))
        assertSame("thread", storedSms(), storedSms(threadId = 8))
        assertSame("date sent", storedSms(), storedSms(dateSentMs = MADE_UP_TIME - 5))
        assertSame("id", storedSms(), storedSms(id = 70))
    }

    private val from = Party(PartyRole.FROM, phoneSender(1))
    private val other = Party(PartyRole.TO, phoneSender(2))

    private fun picture(
        parties: List<Party> = listOf(from, other),
        subject: String? = "Made-up subject",
        parts: List<StoredPart> = listOf(textPart(0, "one"), filePart(1, hashA), textPart(2, "two")),
    ) = storedMms(parties = parties, subject = subject, parts = parts)

    @Test
    fun anotherPartOrderSubjectOrAttachmentChangesTheExactPrint() {
        val swapped = listOf(textPart(0, "one"), textPart(1, "two"), filePart(2, hashA))
        assertOnlyExactDiffers("part order", picture(), picture(parts = swapped))
        assertOnlyExactDiffers("subject", picture(), picture(subject = "Another subject"))
        val changed = listOf(textPart(0, "one"), filePart(1, hashB), textPart(2, "two"))
        assertFalse(prints(picture()).exact == prints(picture(parts = changed)).exact)
        assertFalse(prints(picture()).fingerprint == prints(picture(parts = changed)).fingerprint)
    }

    @Test
    fun theFingerprintTakesAttachmentsInHashOrderAndLeavesOutTheLayout() {
        val one = listOf(filePart(0, hashA), filePart(1, hashB))
        val turned = listOf(filePart(0, hashB), filePart(1, hashA))
        assertOnlyExactDiffers("attachment order", picture(parts = one), picture(parts = turned))
        val layout = one + filePart(2, hashA, contentType = "application/smil")
        assertOnlyExactDiffers("layout part", picture(parts = one), picture(parts = layout))
    }

    @Test
    fun ownNumberWrittenTwoWaysChangesNeitherPrint() {
        val long = picture(parties = listOf(from, other, Party(PartyRole.TO, "+915550000009")))
        val short = picture(parties = listOf(from, Party(PartyRole.TO, "555 000 0009"), other))
        val without = picture(parties = listOf(from, other))

        assertSame("own number written two ways", long, short)
        assertSame("own number left out", long, without)
    }

    @Test
    fun anotherParticipantChangesOnlyTheExactPrintOfAReceivedPicture() {
        val wider = picture(parties = listOf(from, other, Party(PartyRole.CC, phoneSender(3))))

        assertOnlyExactDiffers("participant", picture(), wider)
    }

    @Test
    fun aSentPictureIsKnownByItsRecipientsInAnyOrder() {
        val third = Party(PartyRole.CC, phoneSender(3))
        val one = storedMms(box = MessageBox.SENT, parties = listOf(other, third))
        val turned =
            storedMms(
                box = MessageBox.SENT,
                parties = listOf(third, other, Party(PartyRole.FROM, "insert-address-token")),
            )
        val fewer = storedMms(box = MessageBox.SENT, parties = listOf(other))

        assertSame("order and own placeholder", one, turned)
        assertBothDiffer("fewer recipients", one, fewer)
    }

    @Test
    fun missingAndEmptyFieldsGiveDifferentExactPrints() {
        assertOnlyExactDiffers("subject", picture(subject = null), picture(subject = ""))
        assertFalse(
            prints(picture(parts = listOf(filePart(0, null)))).exact ==
                prints(picture(parts = listOf(filePart(0, "")))).exact,
        )
    }

    @Test
    fun aPictureThatCannotBeReadEqualsOnlyItself() {
        fun unreadable(id: Long) = storedMms(id = id, parts = listOf(filePart(0, null)))

        assertEquals(prints(unreadable(1)).exact, prints(unreadable(1)).exact)
        assertOnlyExactDiffers("another unreadable one", unreadable(1), unreadable(2))
    }

    @Test
    fun aPictureNotDownloadedIsKnownByItsTransactionAndSize() {
        fun notice(
            transaction: String? = "t1",
            location: String? = "http://mms.example/1",
            size: Long? = 10,
        ) = storedMms(parts = emptyList(), notice = PictureNotice(transaction, location, size))

        assertOnlyExactDiffers("location", notice(), notice(location = "http://mms.example/2"))
        assertBothDiffer("transaction", notice(), notice(transaction = "t2"))
        assertBothDiffer("size", notice(), notice(size = 11))
        assertOnlyExactDiffers("no location", notice(location = null), notice(location = ""))
    }

    @Test
    fun partsWithTheSameIndexGiveTheSamePrintsInAnyOrder() {
        val cases =
            mapOf(
                "texts" to listOf(textPart(0, "one"), textPart(0, "two")),
                "hashes" to listOf(filePart(0, hashA), filePart(0, hashB)),
                "types" to listOf(filePart(0, hashA), filePart(0, hashA, contentType = "image/png")),
                "lengths" to listOf(filePart(0, hashA), filePart(0, hashA, byteLength = 101)),
            )

        cases.forEach { (case, parts) ->
            assertSame(case, picture(parts = parts), picture(parts = parts.reversed()))
        }
    }

    @Test
    fun ownNumberIsLeftOutInEveryWayItIsWritten() {
        val without = picture(parties = listOf(from, other))

        listOf("5550000009", "05550000009", "+91 5550000009").forEach {
            val with = picture(parties = listOf(from, other, Party(PartyRole.TO, it)))
            assertSame("own number", without, with)
        }
    }

    @Test
    fun aForeignNumberThatEndsLikeTheOwnOneStaysInTheExactPrint() {
        val without = picture(parties = listOf(from, other))
        val with = picture(parties = listOf(from, other, Party(PartyRole.CC, "+445550000009")))

        assertOnlyExactDiffers("foreign member", without, with)
    }

    @Test
    fun aPrintDoesNotShowItself() {
        assertEquals("Prints(hidden)", prints(storedSms()).toString())
    }
}
