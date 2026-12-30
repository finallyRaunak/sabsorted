// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.SearchRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.RecordingDriver
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.fake.note
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.search.searchText
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import kotlin.random.Random

private const val RANDOM_TEXTS = 300

class StoredSearchRepositoryTest {
    private val recorder = RecordingDriver()

    @get:Rule val databases = TestDatabases { GuardedDriver(recorder) }

    private val store = FakeMessageStore()
    private val phone = FakePhone()
    private val open = OpenDatabases({ databases.user }, { databases.derived })
    private val notes = Notes()
    private var indexThere by open::derivedThere

    // A note as an act leaves it in user.db.
    private inner class Notes {
        operator fun plusAssign(note: MessageDecisionRow) {
            runBlocking { databases.user.dao().insertNote(note) }
        }
    }

    private val repository =
        StoredSearchRepository(
            databases = open,
            store = store,
            clock = phone,
            ownNumbers = { OwnNumbers() },
        )

    private fun at(day: String) =
        LocalDate
            .parse(day)
            .atTime(12, 0)
            .atZone(phone.timeZone)
            .toInstant()
            .toEpochMilli()

    @Suppress("LongParameterList") // One for each thing a test varies.
    private suspend fun add(
        id: Long,
        body: String,
        dateMs: Long = at("2026-05-10") + id,
        placement: MessagePlace = MessagePlace.INBOX,
        category: Category = Category.GENERAL,
        extra: String = "",
        message: StoredMessage = storedSms(id = id, body = body, dateMs = dateMs),
    ): StoredMessage {
        store.add(message)
        val rowId =
            databases.derived.dao().insertRow(
                messageRow(
                    kind = message.ref.kind,
                    providerId = id,
                    listDateMs = dateMs,
                    exactPrint = printsOf(message, OwnNumbers()).exact,
                    placement = placement,
                    category = category,
                ),
            )
        databases.derived.dao().putSearch(listOf(SearchRow(rowId, searchText(body), "", extra)))
        return message
    }

    private suspend fun imported() = databases.derived.dao().putState(SyncKey.IMPORT_FINISHED, "1")

    private suspend fun search(
        typed: String,
        filter: SearchFilter = SearchFilter(),
        after: SearchPosition? = null,
        limit: Int = 20,
    ) = repository.search(typed, filter, after, limit)

    private suspend fun found(
        typed: String,
        filter: SearchFilter = SearchFilter(),
    ) = search(typed, filter).messages.map { it.handle.ref.id }

    @Test
    fun aHindiWordIsFoundWholeAndByItsStartButNotByItsMiddle() =
        runBlocking {
            add(1, "आपका किराया जमा हुआ।")

            assertEquals(listOf(1L), found("किराया"))
            assertEquals(listOf(1L), found("किरा"))
            assertEquals(emptyList<Long>(), found("राया"))
            assertEquals(emptyList<Long>(), found("किराया बाकी"))
        }

    @Test
    fun aPictureMessageIsFoundWithItsSubjectAndText() =
        runBlocking {
            val parts = listOf(textPart(0, "Made-up lunch plan"))
            val picture = storedMms(id = 1, dateMs = at("2026-05-10"), subject = "Made-up subject", parts = parts)
            add(1, "Made-up subject Made-up lunch plan", dateMs = picture.dateMs, message = picture)

            val shown = search("lunch").messages.single()

            assertTrue("subject", "Made-up subject" in shown.body)
            assertTrue("text", "Made-up lunch plan" in shown.body)
        }

    @Test
    fun devanagariAndOrdinaryDigitsFindEachOther() =
        runBlocking {
            add(1, "शेष १२४० रुपये")
            add(2, "Balance 5678 left")

            assertEquals(listOf(1L), found("1240"))
            assertEquals(listOf(2L), found("५६७८"))
        }

    @Test
    fun anAmountIsFoundHoweverItIsWrittenAndNotByItsEnd() =
        runBlocking {
            add(1, "Paid Rs 1,240.00 to Demo Store")
            add(2, "Paid ₹1,240 to Demo Store")

            assertEquals(listOf(2L, 1L), found("1240"))
            assertEquals(listOf(2L, 1L), found("1,240.00"))
            assertEquals(emptyList<Long>(), found("240"))
        }

    @Test
    fun aMonthFindsWhatIsDatedInItAndWhatNamesItInAnyYear() =
        runBlocking {
            add(1, "Demo rent note", dateMs = at("2024-03-31"))
            add(2, "Demo rent note", dateMs = at("2026-03-01"))
            add(3, "Demo rent due in March", dateMs = at("2026-05-02"))
            add(4, "Demo rent note", dateMs = at("2026-04-01"))
            add(5, "Demo other note", dateMs = at("2026-03-02"))

            assertEquals(listOf(3L, 2L, 1L), found("rent march"))
            assertEquals(listOf(2L, 1L), found("rent मार्च"))
            assertEquals(listOf(2L), found("rent march 2026"))
            assertEquals(listOf(5L, 2L), found("march", SearchFilter(month = YearMonth.of(2026, 3))))
        }

    @Test
    fun aCurrencyWordTypedBeforeOrAfterAnAmountDoesNotHideIt() =
        runBlocking {
            add(1, "Paid ₹1,240.00")
            add(2, "Paid ₹500")

            listOf("1240 rs", "रु 1240", "1240 रुपये").forEach { assertEquals(it, listOf(1L), found(it)) }
            listOf("500 रुपये", "रुपए 500", "inr 500").forEach { assertEquals(it, listOf(2L), found(it)) }
        }

    @Test
    fun aHindiMonthDoesNotFindTheWordItsShortFormAlsoIs() =
        runBlocking {
            add(1, "जन धन खाता")
            add(2, "नव वर्ष शुभ हो")
            add(3, "5 जन तक भरें")
            add(4, "5 नव तक भरें")

            assertEquals(listOf(3L), found("जनवरी"))
            assertEquals(listOf(4L), found("नवंबर"))
            assertEquals(listOf(3L), found("5 जन"))
            assertEquals(listOf(1L), found("जन धन"))
            assertEquals(listOf(2L), found("नव वर्ष"))
        }

    @Test
    fun theBinIsNeverSearchedAndSpamAndBlockedShowTheirPlace() =
        runBlocking {
            add(1, "demo word", placement = MessagePlace.BIN)
            add(2, "demo word", placement = MessagePlace.SPAM)
            add(3, "demo word", placement = MessagePlace.BLOCKED)
            add(4, "demo word", placement = MessagePlace.ARCHIVE)
            val justBinned = add(5, "demo word")
            notes += note(5, binAt = 1, exactPrint = printsOf(justBinned, OwnNumbers()).exact)

            assertEquals(
                listOf(4L to MessagePlace.ARCHIVE, 3L to MessagePlace.BLOCKED, 2L to MessagePlace.SPAM),
                search("demo").messages.map { it.handle.ref.id to it.place },
            )
        }

    @Test
    fun aDraftIsNotFoundWhetherItsRowOrOnlyTheStoreSaysSo() =
        runBlocking {
            val draft = storedSms(id = 1, body = "demo word", box = MessageBox.DRAFT)
            add(1, "demo word", message = draft)
            // Its row is of the message as it was; the store holds a draft under the id by now.
            add(2, "demo word")
            store.replace(
                MessageRef(MessageKind.SMS, 2),
                storedSms(id = 2, body = "demo word", dateMs = at("2026-05-10") + 2, box = MessageBox.DRAFT),
            )
            add(3, "demo word", message = storedSms(id = 3, body = "demo word", box = MessageBox.OUTBOX))

            assertEquals(listOf(3L), found("demo"))
        }

    @Test
    fun draftsBetweenTheHitsNeitherShortenAPageNorEndTheSearch() =
        runBlocking {
            (1L..9L).forEach { id ->
                val box = if (id % 3 == 0L) MessageBox.INBOX else MessageBox.DRAFT
                add(id, "demo word", message = storedSms(id = id, body = "demo word", box = box))
            }

            val first = search("demo", limit = 2)

            assertEquals(listOf(9L, 6L), first.messages.map { it.handle.ref.id })
            val second = search("demo", after = first.next, limit = 2)
            assertEquals(listOf(3L), second.messages.map { it.handle.ref.id })
            assertNull(second.next)
        }

    @Test
    fun aCategoryNarrowsTheResultsAndAStarShows() =
        runBlocking {
            add(1, "demo word", category = Category.MONEY)
            val starred = add(2, "demo word")
            notes += note(2, starredAt = 1, exactPrint = printsOf(starred, OwnNumbers()).exact)

            assertEquals(listOf(1L), found("demo", SearchFilter(category = Category.MONEY)))
            assertEquals(listOf(true, false), search("demo").messages.map { it.isStarred })
        }

    @Test
    fun theTextOfAHitComesFromTheStoreAndThePageIsFilledPastOnesThatAreGoneOrReplaced() =
        runBlocking {
            (1L..7L).forEach { add(it, "demo word $it", dateMs = at("2026-05-10")) }
            store.remove(MessageRef(MessageKind.SMS, 6))
            store.replace(
                MessageRef(MessageKind.SMS, 5),
                storedSms(body = "another message", dateMs = at("2026-05-11")),
            )

            val first = search("demo", limit = 3)

            assertEquals(listOf(7L, 4L, 3L), first.messages.map { it.handle.ref.id })
            assertEquals("demo word 7", first.messages.first().body)
            val second = search("demo", after = first.next, limit = 3)
            assertEquals(listOf(2L, 1L), second.messages.map { it.handle.ref.id })
            assertNull(second.next)
        }

    @Test
    fun aSearchIsNotCompleteBeforeTheImportEnds() =
        runBlocking {
            add(1, "demo word")

            assertEquals(false, search("demo").complete)
            imported()
            assertEquals(true, search("demo").complete)
            assertEquals(true, search("absent").complete)
        }

    @Test
    fun anIndexThatCannotBeOpenedIsNeverAnAnswerThatNothingIsThere() =
        runBlocking {
            add(1, "demo word")
            imported()
            indexThere = false

            val page = search("demo")

            assertEquals(0, page.messages.size)
            assertEquals(false, page.complete)
        }

    @Test
    fun aPageThatEndsBecauseTheIndexWasLostKeepsItsPlace() =
        runBlocking {
            (1L..3L).forEach { add(it, "demo word") }
            val first = search("demo", limit = 1)
            indexThere = false

            val lost = search("demo", after = first.next, limit = 1)

            assertEquals(first.next, lost.next)
            assertEquals(false, lost.complete)
            indexThere = true
            assertEquals(listOf(2L), search("demo", after = lost.next, limit = 1).messages.map { it.handle.ref.id })
        }

    @Test
    fun aStoreThatCannotBeReadIsAFailureAndNotAnEmptyResult() {
        runBlocking { add(1, "demo word") }
        store.ready = false

        assertThrows(ListUnavailable::class.java) { runBlocking { search("demo") } }
    }

    @Test
    fun whateverIsTypedNeverFails() =
        runBlocking {
            add(1, "near or far")
            imported()

            listOf("\"*:()-NEAR OR", "", "   ", "\"", "-", "a".repeat(5_000), "x ".repeat(500), "99999999999999999999")
                .forEach { assertNotNull(search(it)) }
            val random = Random(1)
            repeat(RANDOM_TEXTS) { round ->
                val typed = String(CharArray(random.nextInt(1, 24)) { random.nextInt(0, 0x2100).toChar() })
                assertNotNull("random text $round", search(typed))
            }
            assertEquals(listOf(1L), found("\"NEAR\" OR*"))
            assertEquals(0, search("").messages.size)
        }

    @Test
    fun theWordsAreLookedUpInTheFullTextIndexAndTheRowsReadInListOrder() =
        runBlocking {
            add(1, "demo word")
            search("demo march", after = SearchPosition(Long.MAX_VALUE, Long.MAX_VALUE))

            val plan = recorder.plansOf(databases.derivedFile.path, "message m").single()

            assertTrue("index of words", plan.any { "VIRTUAL TABLE INDEX" in it })
            assertTrue("list order", plan.any { "index_message_list_date_ms" in it })
            assertTrue("no sort of all hits", plan.none { "TEMP B-TREE" in it })
        }

    private fun searchFailingAt(
        derivedFails: Boolean,
        userFails: Boolean,
    ): StoredSearchRepository {
        val failing =
            object : OpenDatabases({ databases.user }, { databases.derived }) {
                override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? {
                    check(!derivedFails) { "made-up failure" }
                    return super.derived(work)
                }

                override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? {
                    check(!userFails) { "made-up failure" }
                    return super.user(work)
                }
            }
        return StoredSearchRepository(failing, store, phone) { OwnNumbers() }
    }

    @Test
    fun aDatabaseThatThrowsIsAListThatCannotBeHad() =
        runBlocking {
            add(1, "Made-up lunch")

            listOf(searchFailingAt(true, false), searchFailingAt(false, true)).forEach { failing ->
                assertThrows(ListUnavailable::class.java) {
                    runBlocking { failing.search("lunch", SearchFilter(), null, 10) }
                }
            }
        }

    @Test
    fun aMessageThatArrivedWithoutARowLeavesTheSearchIncomplete() =
        runBlocking {
            add(1, "Made-up lunch")
            imported()
            assertTrue(search("lunch").complete)

            store.add(storedSms(id = 2, body = "Made-up lunch again"))

            assertEquals(false, search("lunch").complete)
        }

    @Test
    fun aMessageWithoutARowBelowTheNewestLeavesTheSearchIncomplete() =
        runBlocking {
            store.add(storedSms(id = 1, body = "Made-up lunch"))
            add(2, "Made-up dinner")
            imported()

            assertEquals(false, search("lunch").complete)
        }
}
