// A store that keeps a message in another form than it was given (DATA-42): a further restore of the same file
// adds nothing, and a message that only looks like one of the phone is still added.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.store.AddedSms
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val SECOND = 1_000L
private const val TWINS = 50

// Ten digits of no one, as a number written without its country.
private const val LOCAL = "5550000001"

class RestoreAgainTest {
    @get:Rule
    internal val world = RestoreWorld()

    private fun AddedSms.with(
        address: String? = this.address,
        body: String = this.body,
        dateMs: Long = this.dateMs,
    ) = AddedSms(address, body, dateMs, dateSentMs, box, isRead)

    private suspend fun RestoreWorld.told() = engine.progress.first().let { listOf(it.added, it.alreadyHere) }

    private fun addsNothingTheSecondTime(
        records: List<BackupRecord.Sms>,
        change: AddedSms.() -> AddedSms,
    ) = world.run {
        file(*records.toTypedArray())
        adding.rewrite = { it.change() }

        restore()
        assertEquals(listOf(records.size, 0), told())
        assertEquals(records.size, messages().size)

        restore()

        assertEquals(listOf(0, records.size), told())
        assertEquals(records.size, messages().size)
    }

    private fun some(
        address: String = phoneSender(1),
        body: (Int) -> String = { "Made-up message $it" },
    ) = (1..3).map { sms(it, body = body(it), address = address, date = TIME + it * SECOND + 7) }

    private fun twins(body: String = "Made-up same") = (1..TWINS).map { sms(it, body = body, date = TIME + 7) }

    private val cutToSeconds: AddedSms.() -> AddedSms = { with(dateMs = dateMs / SECOND * SECOND) }

    @Test
    fun aStoreThatCutsTheTimeToSeconds() = addsNothingTheSecondTime(some(), cutToSeconds)

    @Test
    fun aStoreThatCutsTheTimeOfIdenticalMessages() = addsNothingTheSecondTime(twins(), cutToSeconds)

    @Test
    fun aStoreThatTrimsTheText() =
        addsNothingTheSecondTime(some { " \nMade-up padded $it \n" }) { with(body = body.trim()) }

    @Test
    fun aStoreThatTrimsTheTextOfIdenticalMessages() =
        addsNothingTheSecondTime(twins("Made-up same ")) { with(body = body.trim()) }

    @Test
    fun aStoreThatAddsSpaceToTheText() = addsNothingTheSecondTime(some()) { with(body = "$body \n") }

    @Test
    fun aStoreThatChangesLineEnds() =
        addsNothingTheSecondTime(some { "Made-up $it\r\nsecond\rthird" }) {
            with(body = body.replace("\r\n", "\n").replace('\r', '\n'))
        }

    @Test
    fun aStoreThatAddsTheCountryCode() =
        addsNothingTheSecondTime(some(address = LOCAL)) { with(address = "+91$address") }

    @Test
    fun aStoreThatDropsTheCountryCode() =
        addsNothingTheSecondTime(some(address = "+91$LOCAL")) { with(address = address?.removePrefix("+91")) }

    @Test
    fun aStoreThatAddsTheCountryCodeAndCutsTheTime() =
        addsNothingTheSecondTime(some(address = LOCAL)) {
            with(address = "+91$address", dateMs = dateMs / SECOND * SECOND)
        }

    private fun isAdded(
        onPhone: String,
        inFile: String,
        date: Long = TIME,
    ) = world.run {
        sync.store.add(storedSms(1, body = onPhone, dateMs = TIME))
        file(sms(1, body = inFile, date = date))

        restore()

        assertEquals(2, messages().size)
    }

    @Test
    fun anotherTextOfTheSameTimeIsAdded() = isAdded("Made-up abc", "Made-up abd")

    @Test
    fun anotherSpaceInsideTheTextIsAnotherText() = isAdded("Made-up a b", "Made-up ab")

    @Test
    fun theSameTextPaddedButOfAnotherMillisecondIsAdded() {
        world.run {
            sync.store.add(storedSms(1, body = "Made-up words", dateMs = TIME + 5))
            file(sms(1, body = "Made-up words ", date = TIME + 6))

            restore()

            assertEquals(2, messages().size)
        }
    }

    @Test
    fun theFormThatIsHereToTheLetterTakesItsOwnRecordFirst() =
        world.run {
            sync.store.add(storedSms(1, body = "Made-up words ", dateMs = TIME))
            file(
                sms(1, body = "Made-up words", date = TIME),
                sms(2, body = "Made-up words ", date = TIME),
                BackupRecord.MessageNote(n = 2, binAt = TIME),
            )

            restore()

            assertEquals(listOf("Made-up words", "Made-up words "), messages().map { it.body }.sortedBy { it })
            assertEquals(true, noteOf(messages().single { it.ref.id == 1L }.ref)?.binAt != null)
            assertNull(noteOf(messages().single { it.ref.id != 1L }.ref))
        }

    // Two forms in the file and one on the phone: which of them it is cannot be told, so both are added.
    @Test
    fun ofTwoDifferingRecordsThatCouldBeTheOneHereNeitherIsLeftOut() =
        world.run {
            sync.store.add(storedSms(1, body = "Made-up words", dateMs = TIME))
            file(sms(1, body = "Made-up words ", date = TIME), sms(2, body = " Made-up words", date = TIME))

            restore()

            assertEquals(3, messages().size)
        }

    @Test
    fun ofTwoDifferingMessagesHereNeitherStandsForTheRecord() =
        world.run {
            sync.store.add(storedSms(1, body = "Made-up words ", dateMs = TIME))
            sync.store.add(storedSms(2, body = " Made-up words", dateMs = TIME))
            file(sms(1, body = "Made-up words", date = TIME))

            restore()

            assertEquals(3, messages().size)
        }

    @Test
    fun identicalOnesPairAsManyAsThereAre() =
        world.run {
            repeat(2) { sync.store.add(storedSms(it + 1L, body = "Made-up same", dateMs = TIME)) }
            file(*(1..3).map { sms(it, body = "Made-up same ", date = TIME) }.toTypedArray())

            restore()

            assertEquals(listOf(1, 2), told())
            assertEquals(3, messages().size)
        }
}
