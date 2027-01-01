package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.decisions.DecisionLock
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.NO_HOOK
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.settings.TestStores
import com.itoolverse.sabsorted.data.sync.Arrivals
import com.itoolverse.sabsorted.data.sync.ContactChanges
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.LightPass
import com.itoolverse.sabsorted.data.sync.MessageSorting
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.sync.SenderFactsReader
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.di.KnownNumbers
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val GARBAGE = byteArrayOf(-1, -1, -1, -1, 7, 7, 7)

/** A damaged phone state file that can be neither copied nor replaced, under the real store of it. */
class UnreadablePhoneStateTest {
    private val own = phoneSender(9)

    @get:Rule val sync = SyncWorld()

    @get:Rule val folder = TemporaryFolder()

    private val world by lazy { ListWorld(sync) }
    private val stores by lazy {
        TestStores(folder.root).also {
            // In the way of the copy, so that the file is left as it is.
            it.damaged.writeText("in the way")
            it.phoneStateFile.writeBytes(GARBAGE)
        }
    }
    private val known by lazy { KnownNumbers(stores.phoneState) }
    private val countries by lazy { Countries(stores.phoneState, sync.phone) }

    @After
    fun close() = stores.close()

    private suspend fun fill() {
        val first = world.message(1, sender = 1, body = "Made-up lunch.")
        val second = world.message(2, sender = 2)
        world.index(first, second)
        world.archive(2)
        world.star(first)
        // Without a row, so that its keys are made as the list is read.
        sync.store.add(
            storedMms(
                id = 3,
                parties = listOf(Party(PartyRole.FROM, phoneSender(3)), Party(PartyRole.TO, phoneSender(4))),
                dateMs = first.dateMs + 1_000_000,
            ),
        )
    }

    private fun lists(numbers: suspend () -> OwnNumbers = known::now) =
        StoredMessageRepository(
            databases = world.databases,
            store = sync.store,
            sims = sync.phone,
            formatter = sync.phone,
            countries = countries,
            ownNumbers = numbers,
            observed = emptyList(),
            importProgress = flowOf(ImportProgress.NotStarted),
        )

    private suspend fun <T> first(pager: Pager<T>) = pager.next(30)

    @Test
    fun everyListAndSearchStillAnswer() =
        runBlocking {
            fill()
            val lists = lists()

            suspend fun chats(
                place: MessagePlace,
                category: Category? = null,
            ) = first(lists.chats(place, category)).map { it.newest.handle.ref.id }

            assertEquals(listOf(3L, 1L), chats(MessagePlace.INBOX))
            assertEquals(listOf(2L), chats(MessagePlace.ARCHIVE))
            assertEquals(listOf(1L), chats(MessagePlace.INBOX, Category.PEOPLE))
            assertEquals(listOf(1L), first(lists.chat(world.key(1))).map { it.handle.ref.id })
            assertEquals(listOf(1L), first(lists.starred()).map { it.handle.ref.id })
            val search = StoredSearchRepository(world.databases, sync.store, sync.phone, known::now)
            val found = search.search("lunch", SearchFilter(), null, 10)
            assertEquals(listOf(1L), found.messages.map { it.handle.ref.id })
            assertEquals(false, found.complete)
        }

    // Each names this phone's number, which the print in its row and its note leaves out.
    private suspend fun fillNamingOwn() {
        sync.phoneState.update { it.copy(ownNumbers = mapOf(1 to own)) }

        fun picture(
            id: Long,
            box: MessageBox,
            vararg others: Int,
        ): StoredMessage {
            val incoming = box == MessageBox.INBOX
            val from = if (incoming) phoneSender(others.first()) else own
            val to =
                if (incoming) {
                    listOf(
                        own,
                    ) + others.drop(1).map { phoneSender(it) }
                } else {
                    others.map { phoneSender(it) }
                }
            return storedMms(
                id = id,
                parties = listOf(Party(PartyRole.FROM, from)) + to.map { Party(PartyRole.TO, it) },
                dateMs = MADE_UP_TIME + id * 60_000,
                box = box,
                parts = listOf(textPart(0, "Made-up picture $id.")),
            ).also { sync.store.add(it) }
        }

        val one = picture(11, MessageBox.INBOX, 1)
        val sent = picture(12, MessageBox.SENT, 1)
        val group = picture(13, MessageBox.INBOX, 1, 4)
        val sentGroup = picture(14, MessageBox.SENT, 5, 6)
        val starred = picture(15, MessageBox.INBOX, 1)
        val binned = picture(16, MessageBox.INBOX, 1)
        val archived = picture(17, MessageBox.INBOX, 2)
        world.index(one, sent, group, sentGroup, starred, binned, archived)
        world.star(starred)
        world.bin(binned)
        val keyOfArchived = sync.rows().single { it.providerId == archived.ref.id }.chatKey
        check(sync.decisions.setArchived(keyOfArchived, true).outcome == DecisionOutcome.DONE)
        sync.catchUp.run()
    }

    private fun ShownMessage.seen() =
        listOf(handle.ref.id, handle.exactPrint, chatKey, place, category, reason, isStarred, listDateMs).toString()

    /** All that the lists, each chat of them and search show. */
    private suspend fun everything(numbers: suspend () -> OwnNumbers): List<String> {
        val lists = lists(numbers)
        val seen = mutableListOf<String>()
        val keys = mutableSetOf<String>()
        for (place in MessagePlace.entries) {
            for (category in listOf(null, Category.PEOPLE)) {
                first(lists.chats(place, category)).forEach {
                    seen += "$place $category ${it.newest.seen()}"
                    keys += it.chatKey
                }
            }
        }
        keys.sorted().forEach { key -> first(lists.chat(key)).forEach { seen += "chat $key ${it.seen()}" } }
        first(lists.starred()).forEach { seen += "starred ${it.seen()}" }
        val search = StoredSearchRepository(world.databases, sync.store, sync.phone, numbers)
        search.search("picture", SearchFilter(), null, 30).messages.forEach { seen += "found ${it.seen()}" }
        return seen
    }

    @Test
    fun picturesThatNameTheOwnNumberShowAsWithTheNumbersKnown() =
        runBlocking {
            fillNamingOwn()

            val expected = everything { OwnNumbers(listOf(own)) }

            assertTrue("something to compare", expected.size > 15)
            assertEquals(expected, everything(known::now))
        }

    @Test
    fun noChatIsPinnedOrMutedWhileTheNumbersCannotBeRead() =
        runBlocking {
            fill()
            val writer =
                DecisionWriter(
                    sync.databases,
                    sync.store,
                    countries,
                    sync.phone,
                    known::now,
                    sync.phone,
                    DecisionLock(),
                )
            val decisions = StoredDecisionRepository(sync.databases, writer, sync.catchUp, NO_HOOK) {}

            assertEquals(DecisionOutcome.UNAVAILABLE, decisions.setPinned(world.key(1), true).outcome)
            assertEquals(DecisionOutcome.UNAVAILABLE, decisions.setGroupMuted(world.key(1), true).outcome)
            assertEquals(emptyList<Any>(), sync.user.dao().chatDecisions(listOf(world.key(1))))
        }

    @Test
    fun anActAndAPassWriteNothing() =
        runBlocking {
            fill()
            val notes = sync.user.dao().info()
            val rows = sync.rows().size
            val writer =
                DecisionWriter(
                    sync.databases,
                    sync.store,
                    countries,
                    sync.phone,
                    known::now,
                    sync.phone,
                    DecisionLock(),
                )
            val decisions = StoredDecisionRepository(sync.databases, writer, sync.catchUp, NO_HOOK) {}

            assertEquals(DecisionOutcome.UNAVAILABLE, decisions.setArchived(world.key(1), true).outcome)
            assertEquals(
                DecisionOutcome.UNAVAILABLE,
                decisions.moveToBin(listOf(sync.handle(world.message(4)))).outcome,
            )
            assertEquals(PassEnd.FAILED, pass(writer).run())

            assertEquals(
                notes?.lastChange,
                sync.user
                    .dao()
                    .info()
                    ?.lastChange,
            )
            assertEquals(rows, sync.rows().size)
            assertTrue(sync.noteAt(world.ref(4)) == null)
        }

    private fun pass(decisions: DecisionWriter): LightPass {
        val senders = SenderFactsReader(sync.phone, sync.store, sync.phone, known::now)
        val writer =
            MessageWriter(
                sync.databases,
                sync.store,
                sync.phone,
                sync.lock,
                sync.catchUp,
                decisions,
                MessageSorting(senders, countries, known::now, sync.phone),
                countries,
                sync.phone,
                known::now,
                sync.phone,
            )
        val contacts = ContactChanges(sync.phone, sync.databases, sync.lock, sync.phone, known::now)
        val arrivals = Arrivals(sync.store, writer, sync.databases, sync.lock, contacts, sync.phone)
        return LightPass(
            sync.store,
            sync.databases,
            writer,
            arrivals,
            sync.lock,
            sync.catchUp,
            sync.phone,
            known::now,
            sync.phone,
        )
    }
}
