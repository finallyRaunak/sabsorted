// Which record of a file gets which message, where records look alike once parts of them are left out.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val WORDS = "Made-up words"
private const val BIG = 40_000_000L
private const val ROUNDS = 25
private const val MOST = 3
private const val PLAIN = 0
private const val MANY = 40

class PairingOrderTest {
    @get:Rule
    internal val world = RestoreWorld()

    private val video = filePart(1, shaOf(byteArrayOf(1)), "video/mp4", BIG)

    private fun picture(
        id: Long,
        vararg parts: StoredPart,
        text: String = WORDS,
    ) = storedMms(id, dateMs = TIME, parts = listOf(textPart(0, text)) + parts)

    // The record of a message whose video was too large for the file. [whole] is what it claims to be.
    private fun cut(
        n: Int,
        whole: StoredMessage?,
        words: String = WORDS,
        left: List<FilePart> = listOf(FilePart(1, "video/mp4", null, null, BIG, leftOut = true)),
        from: String = phoneSender(1),
    ): BackupRecord.Mms {
        val record = mms(n, listOf(text(0, words)) + left, from = from, date = TIME)
        return BackupRecord.Mms(
            n = n,
            addresses = record.addresses,
            date = record.date,
            box = record.box,
            read = true,
            parts = record.parts,
            contentPrint = whole?.let { world.sync.exactOf(it) },
            exactPrint = whole?.let { world.sync.exactOf(it) },
        )
    }

    private fun words(
        n: Int,
        words: String = WORDS,
    ) = mms(n, listOf(text(0, words)), date = TIME)

    private fun binned(n: Int) = BackupRecord.MessageNote(n = n, binAt = TIME, starredAt = TIME)

    private suspend fun RestoreWorld.binnedRefs(): List<MessageRef> =
        messages().map { it.ref }.filter { noteOf(it)?.binAt != null }

    @Test
    fun theWholeMessageTakesItsOwnRowWhicheverComesFirst() {
        for (isCutFirst in listOf(true, false)) {
            world.sync.reset()
            world.adding = FakeAddingStore(world.sync.store) { world.sync.phone.ready }
            world.restart()
            world.run {
                val mine = sync.store.add(picture(1))
                val records = listOf(cut(1, picture(2, video)), words(2))
                val inOrder = if (isCutFirst) records else records.reversed()
                file(*(inOrder + binned(1)).toTypedArray())

                assertEquals(1, counts().toAdd)
                restore()

                assertEquals("cut first: $isCutFirst", null, noteOf(mine)?.binAt)
                assertEquals(2, messages().size)
                assertEquals(1, binnedRefs().size)

                val once = phoneContent()
                restart()
                assertEquals(0, counts().toAdd)
                restore()

                assertEquals(once, phoneContent())
                assertEquals(null, noteOf(mine)?.binAt)
                assertEquals(1, binnedRefs().size)
            }
        }
    }

    @Test
    fun ofTwoIdenticalCaptionsEachRecordFindsItsOwn() =
        world.run {
            val whole = sync.store.add(picture(1, video))
            val plain = sync.store.add(picture(2))
            file(words(1), cut(2, picture(3, video)), binned(2))

            assertEquals(0, counts().toAdd)
            restore()

            assertEquals(listOf(whole), binnedRefs())
            assertEquals(null, noteOf(plain))
        }

    @Test
    fun anEarlierRestoredCopyIsNotAddedAgainAndNotHidden() =
        world.run {
            val copy = sync.store.add(picture(1))
            file(cut(1, picture(2, video)), binned(1))

            assertEquals(0, counts().toAdd)
            restore()
            restart()
            restore()

            assertEquals(1, messages().size)
            assertEquals(emptyList<MessageRef>(), binnedRefs())
            assertEquals(TIME, noteOf(copy)?.starredAt)
        }

    // The process ends with the copy added and no choice applied. The copy is then one that only has the same
    // content, so the file's bin is left off it: it shows, and the other is not touched.
    @Test
    fun anEndBetweenAddingAndTheChoicesHidesNothingElse() =
        world.run {
            val mine = sync.store.add(picture(1))
            file(cut(1, picture(2, video)), words(2), binned(1))
            check(engine.begin(look(), withSettings = false, messagesOnly = false))
            val choicesRead = files.reads + 3
            files.onRead = { if (it == choicesRead) throw Ended() }
            runCatching { engine.goOn() }
            assertEquals(2, messages().size)

            files.onRead = {}
            restart()
            engine.goOn()

            assertEquals(OperationState.DONE, state())
            assertEquals(2, messages().size)
            assertEquals(null, noteOf(mine))
            assertEquals(emptyList<MessageRef>(), binnedRefs())
        }

    @Test
    fun aPrintThatTheRecordsOwnContentGainsaysDoesNotCount() =
        world.run {
            val old = picture(1, text = "Made-up local words")
            val mine = sync.store.add(old)
            file(cut(1, old, words = "Made-up other words", left = emptyList()), binned(1))

            assertEquals(1, counts().toAdd)
            restore()

            assertEquals(null, noteOf(mine))
            assertEquals(2, messages().size)
        }

    @Test
    fun aPrintForPartsLeftOutCountsOnlyWhereTheRestAgrees() =
        world.run {
            val old = picture(1, video, text = "Made-up local words")
            val mine = sync.store.add(old)
            file(cut(1, old), binned(1))

            assertEquals(1, counts().toAdd)
            restore()

            assertEquals(null, noteOf(mine))
        }

    @Test
    fun aPrintOfAMessageAtAnotherTimeDoesNotCount() =
        world.run {
            val old = storedMms(1, dateMs = TIME + 5_000, parts = listOf(textPart(0, WORDS), video))
            val mine = sync.store.add(old)
            file(cut(1, old), binned(1))

            assertEquals(1, counts().toAdd)
            restore()

            assertEquals(null, noteOf(mine))
        }

    @Test
    fun theClaimedPrintOfTheRowItselfBringsTheBin() =
        world.run {
            val mine = sync.store.add(picture(1, video))
            file(cut(1, picture(1, video)), binned(1))

            restore()

            assertEquals(listOf(mine), binnedRefs())
        }

    @Test
    fun aRowThatOnlyFitsGetsNothingThatHidesIt() =
        world.run {
            val mine = sync.store.add(picture(1, video))
            file(cut(1, null), binned(1))

            assertEquals(0, counts().toAdd)
            restore()

            assertEquals(emptyList<MessageRef>(), binnedRefs())
            assertEquals(TIME, noteOf(mine)?.starredAt)
        }

    @Test
    fun aPrintOfAMessageOfAnotherSenderDoesNotCount() =
        world.run {
            val mine = sync.store.add(picture(1, video))
            file(cut(1, picture(1, video), from = phoneSender(2)), binned(1))

            assertEquals(1, counts().toAdd)
            restore()

            assertEquals(null, noteOf(mine))
        }

    @Test
    fun aPrintThatIsNowhereLeavesTheFitToBeFound() =
        world.run {
            val mine = sync.store.add(picture(1, video))
            val other = filePart(1, shaOf(byteArrayOf(9)), "video/mp4", BIG)
            file(cut(1, picture(9, other)), binned(1))

            assertEquals(0, counts().toAdd)
            restore()

            assertEquals(emptyList<MessageRef>(), binnedRefs())
            assertEquals(TIME, noteOf(mine)?.starredAt)
        }

    // The row that holds the whole message is taken first, though one with the very words of the record is there.
    @Test
    fun aBorneOutPrintComesBeforeWhatTheRecordHolds() =
        world.run {
            val whole = sync.store.add(picture(1, video))
            sync.store.add(picture(2))
            file(cut(1, picture(3, video)), binned(1))

            restore()

            assertEquals(listOf(whole), binnedRefs())
        }

    @Test
    fun aCopyWithAnEmptyAddressIsThereAndNotHidden() =
        world.run {
            val parties = listOf(Party(PartyRole.FROM, phoneSender(1)), Party(PartyRole.TO, ""))
            val copy = storedMms(1, parties = parties, dateMs = TIME, parts = listOf(textPart(0, WORDS)))
            val mine = sync.store.add(copy)
            file(cut(1, null), binned(1))

            assertEquals(0, counts().toAdd)
            restore()

            assertEquals(null, noteOf(mine)?.binAt)
            assertEquals(TIME, noteOf(mine)?.starredAt)
        }

    // Read once as the phone is read, and once to see that its print is borne out: not once for each record more.
    @Test
    fun manyLargePicturesOfOneSecondAreReadTwiceAndNoMore() =
        world.run {
            val mine = (1..MANY).map { picture(it.toLong(), video, text = "Made-up words $it") }
            mine.forEach { sync.store.add(it) }
            file(*mine.mapIndexed { at, message -> cut(at + 1, message, "Made-up words ${at + 1}") }.toTypedArray())
            val before = sync.store.messagesRead

            assertEquals(0, counts().toAdd)

            assertEquals(2 * MANY, sync.store.messagesRead - before)
        }

    @Test
    fun morePrintsThanOnePageAllFindTheirRows() =
        world.run {
            val mine = (1..501).map { picture(it.toLong(), video, text = "Made-up words $it") }
            mine.forEach { sync.store.add(it) }
            file(*mine.mapIndexed { at, message -> cut(at + 1, message, "Made-up words ${at + 1}") }.toTypedArray())

            assertEquals(0, counts().toAdd)
        }

    // The file holds U+FFFD for half of a character pair in a long text; the phone still has the half.
    @Test
    fun aTextTheFileHadToAlterStillAgrees() =
        world.run {
            val mine = sync.store.add(picture(1, text = "Made-up \uD800 half"))
            file(cut(1, picture(1, text = "Made-up \uD800 half"), "Made-up \uFFFD half", emptyList()), binned(1))

            assertEquals(0, counts().toAdd)
            restore()

            assertEquals(listOf(mine), binnedRefs())
        }

    @Test
    fun aDifferentPictureAfterFiveHundredAlikeIsSeen() =
        world.run {
            repeat(500) { sync.store.add(picture(it + 1L, filePart(1, shaOf(byteArrayOf(2)), "video/mp4", BIG))) }
            sync.store.add(picture(501, video))
            file(cut(1, null))

            assertEquals(1, counts(RestoreSource.XML).toAdd)
        }

    @Test
    fun aFileOfAnotherRecipeHasNoPrintToBelieve() =
        world.run {
            val mine = sync.store.add(picture(1, video))
            files.file = FakeFile(listOf(manifest(PRINT_RECIPE + 1), cut(1, picture(1, video)), binned(1)))

            restore()

            assertEquals(null, noteOf(mine)?.binAt)
            assertEquals(1, messages().size)
        }

    // A caption by itself (kind 0), and the same caption with one video or another (1 and 2), all of one second.
    // Whatever the order, a bin lands on a message of the phone only if the file binned that very message, no
    // video goes missing, and a second run adds nothing.
    @Test
    fun noOrderOfLookAlikesBinsAnotherMessage() {
        val seed = System.nanoTime()
        println("pairing order seed $seed")
        val random = Random(seed)
        repeat(ROUNDS) { round ->
            world.sync.reset()
            world.adding = FakeAddingStore(world.sync.store) { world.sync.phone.ready }
            world.restart()
            world.run { aRoundOfLookAlikes(random, "seed $seed, round $round") }
        }
    }

    private fun lookAlike(
        kind: Int,
        id: Long,
    ) = if (kind == PLAIN) {
        picture(id)
    } else {
        picture(id, filePart(1, shaOf(byteArrayOf(kind.toByte())), "video/mp4", BIG))
    }

    private suspend fun RestoreWorld.aRoundOfLookAlikes(
        random: Random,
        told: String,
    ) {
        val onPhone = List(random.nextInt(MOST)) { random.nextInt(MOST) }
        val mine = onPhone.mapIndexed { at, kind -> sync.store.add(lookAlike(kind, at + 1L)) to kind }
        val inFile = List(1 + random.nextInt(MOST)) { random.nextInt(MOST) }
        val records = inFile.mapIndexed { at, kind -> asRecord(at + 1, kind) }
        val isBinned = inFile.map { random.nextBoolean() }
        val notes = inFile.indices.filter { isBinned[it] }.map { binned(it + 1) }
        file(*(records + notes).toTypedArray())

        restore()

        val said = "$told, phone $onPhone, file $inFile, binned $isBinned"
        for (kind in 0 until MOST) {
            val hidden = mine.count { it.second == kind && noteOf(it.first)?.binAt != null }
            val asked = inFile.indices.count { isBinned[it] && inFile[it] == kind }
            assertEquals("$said, kind $kind binned $hidden", true, hidden <= asked)
        }
        assertEquals(said, true, messages().size >= maxOf(onPhone.size, inFile.size))
        val once = phoneContent()
        restore()
        assertEquals(said, once, phoneContent())
    }

    private fun asRecord(
        n: Int,
        kind: Int,
    ) = if (kind == PLAIN) words(n) else cut(n, lookAlike(kind, 100))
}
