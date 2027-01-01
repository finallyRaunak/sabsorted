package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private val PHOTO = byteArrayOf(1, 2, 3, 4)

class PairingTest {
    @get:Rule
    internal val world = RestoreWorld()

    private fun phone(
        id: Long,
        body: String,
        date: Long,
        address: String = phoneSender(1),
        box: MessageBox = MessageBox.INBOX,
    ) = world.sync.store.add(storedSms(id, address, body, date, box))

    @Test
    fun lookingCountsAndWritesNothing() =
        world.run {
            phone(1, "Made-up message 1", TIME + 1_000)
            file(sms(1), sms(2))
            val before = phoneContent()

            val counts = counts()

            assertEquals(listOf(2, 1, 1), listOf(counts.inFile, counts.onPhone, counts.toAdd))
            assertEquals(before, phoneContent())
            assertEquals(emptyList<String>(), adding.writes)
            assertEquals(
                0,
                sync.user
                    .restores()
                    .all()
                    .size,
            )
            assertTrue(scratchFolder.list().orEmpty().isEmpty())
            assertEquals(1, files.forgotten)
        }

    @Test
    fun aPhoneWithNoMessageTakesAll() =
        world.run {
            file(sms(1), sms(2, box = FileBox.SENT), sms(3, box = FileBox.FAILED))

            restore()

            assertEquals(
                listOf(MessageBox.FAILED, MessageBox.INBOX, MessageBox.SENT),
                messages().map { it.box }.sortedBy { it.name },
            )
        }

    @Test
    fun ofTwoIdenticalMessagesThereAreAsManyAsTheLargerSideHad() {
        val one = sms(1, "Made-up twin", date = TIME)
        val two = sms(2, "Made-up twin", date = TIME)
        for ((onPhone, inFile) in listOf(1 to 2, 2 to 1, 2 to 2, 0 to 2)) {
            world.sync.store.clear()
            repeat(onPhone) { phone(it + 1L, "Made-up twin", TIME) }
            world.run {
                file(*listOf(one, two).take(inFile).toTypedArray())

                restore()

                assertEquals("$onPhone on the phone, $inFile in the file", maxOf(onPhone, inFile), messages().size)
            }
        }
    }

    @Test
    fun aSecondRunAddsNothing() =
        world.run {
            file(sms(1), sms(2), mms(3, listOf(text(0, "Made-up words"), picturePart(1, PHOTO))), chunk(3, 1, PHOTO))
            restore()
            val once = phoneContent()
            val writes = adding.writes.size

            assertEquals(0, counts().toAdd)
            restore()

            assertEquals(once, phoneContent())
            assertEquals(writes, adding.writes.size)
        }

    @Test
    fun aNumberWithoutItsCountryCodeIsTheSameMessage() =
        world.run {
            phone(1, "Made-up message 1", TIME + 1_000, address = phoneSender(1).removePrefix("+91"))
            file(sms(1))

            assertEquals(0, counts().toAdd)
        }

    @Test
    fun whereTwoCouldBeTheOneItIsAdded() =
        world.run {
            val national = phoneSender(1).removePrefix("+91")
            phone(1, "Made-up message 1", TIME + 1_000, address = national)
            phone(2, "Made-up message 1", TIME + 1_000, address = "0$national")
            file(sms(1))

            assertEquals(1, counts().toAdd)
        }

    @Test
    fun aPictureIsComparedByItsParts() =
        world.run {
            val sha = shaOf(PHOTO)
            world.sync.store.add(
                storedMms(
                    1,
                    dateMs = TIME + 1_000,
                    parts = listOf(textPart(0, "Made-up words"), filePart(1, sha, byteLength = 4)),
                ),
            )
            file(
                mms(1, listOf(text(0, "Made-up words"), picturePart(1, PHOTO))),
                chunk(1, 1, PHOTO),
                mms(2, listOf(text(0, "Made-up words"), picturePart(1, PHOTO)), date = TIME + 1_000),
                chunk(2, 1, byteArrayOf(9, 9, 9, 9)),
            )

            assertEquals(1, counts().toAdd)
        }

    @Test
    fun anExportOfOurOwnPictureWithAPartLeftOutAddsNothing() =
        world.run {
            val sha = shaOf(PHOTO)
            world.sync.store.add(
                storedMms(
                    1,
                    dateMs = TIME + 1_000,
                    parts = listOf(textPart(0, "Made-up words"), filePart(1, sha, "video/mp4", 40_000_000)),
                ),
            )
            val leftOut = FilePart(1, "video/mp4", null, null, null, leftOut = true)
            file(mms(1, listOf(text(0, "Made-up words"), leftOut)))

            assertEquals(0, counts(RestoreSource.XML).toAdd)
        }

    @Test
    fun aPictureThatOnlyFitsGetsNothingThatHidesItWhereTheFileKnowsTheWholeOne() =
        world.run {
            val sha = shaOf(PHOTO)
            val ref =
                sync.store.add(
                    storedMms(
                        1,
                        dateMs = TIME + 1_000,
                        parts = listOf(textPart(0, "Made-up words"), filePart(1, sha, "video/mp4", 40_000_000)),
                    ),
                )
            val leftOut = FilePart(1, "video/mp4", null, null, null, leftOut = true)
            val record = mms(1, listOf(text(0, "Made-up words"), leftOut))
            file(
                BackupRecord.Mms(
                    1,
                    record.addresses,
                    record.date,
                    null,
                    record.box,
                    true,
                    null,
                    record.parts,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    "made-up-other",
                ),
                BackupRecord.MessageNote(n = 1, binAt = TIME, starredAt = TIME),
            )

            restore()

            assertEquals(TIME to null, noteOf(ref)?.starredAt to noteOf(ref)?.binAt)
        }

    @Test
    fun aTextXmlCannotHoldIsStillTheSameMessage() =
        world.run {
            phone(1, "Made-up \u0001 bell", TIME + 1_000)
            file(sms(1, "Made-up \uFFFD bell"))

            assertEquals(0, counts(RestoreSource.XML).toAdd)
            assertEquals(1, counts(RestoreSource.BACKUP).toAdd)
        }

    @Test
    fun aLongTextInChunksPairsAndIsAddedAsText() =
        world.run {
            val long = "Made-up long text. ".repeat(5_000)
            val bytes = long.toByteArray()
            val part = FilePart(0, "text/plain", null, null, bytes.size.toLong())
            val records = arrayOf(mms(1, listOf(part)), chunk(1, 0, bytes))
            file(*records)

            restore()

            assertEquals(
                long,
                messages()
                    .single()
                    .parts
                    .single()
                    .text,
            )
            assertEquals(0, counts(RestoreSource.XML).toAdd)
        }

    @Test
    fun aDraftIsNotTakenForTheMessage() =
        world.run {
            phone(1, "Made-up message 1", TIME + 1_000, box = MessageBox.DRAFT)
            file(sms(1, box = FileBox.SENT))

            assertEquals(1, counts().toAdd)
        }

    @Test
    fun theSameNumberTwiceInAFileIsRefused() =
        world.run {
            file(sms(1), sms(1, "Made-up other"))

            assertTrue(look() is Looked.Refused)
        }
}
