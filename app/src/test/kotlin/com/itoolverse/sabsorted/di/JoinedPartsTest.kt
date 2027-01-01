package com.itoolverse.sabsorted.di

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.alert.ASKED_BY
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.alert.ReadAction
import com.itoolverse.sabsorted.messaging.alert.ReplyRig
import com.itoolverse.sabsorted.messaging.alert.Said
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import com.itoolverse.sabsorted.messaging.fake.FakeHeldFiles
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import com.itoolverse.sabsorted.messaging.fake.SentRowsStore
import com.itoolverse.sabsorted.messaging.hand.End
import com.itoolverse.sabsorted.messaging.hand.EndRecordFile
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.mms.DownloadParts
import com.itoolverse.sabsorted.messaging.mms.Downloader
import com.itoolverse.sabsorted.messaging.mms.PictureRows
import com.itoolverse.sabsorted.messaging.mms.SendFiles
import com.itoolverse.sabsorted.messaging.receive.AlertMemory
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StartStepName
import com.itoolverse.sabsorted.messaging.send.CHAT
import com.itoolverse.sabsorted.messaging.send.Departures
import com.itoolverse.sabsorted.messaging.send.DraftNotes
import com.itoolverse.sabsorted.messaging.send.Forgotten
import com.itoolverse.sabsorted.messaging.send.SendWorld
import com.itoolverse.sabsorted.messaging.send.TEXT
import com.itoolverse.sabsorted.messaging.send.boxRead
import com.itoolverse.sabsorted.messaging.send.fromBox
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.Optional
import javax.inject.Singleton

/** How the modules join the parts: each of these can be undone with every part still right by itself. */
class JoinedPartsTest {
    private fun context(folder: File): Context =
        object : ContextWrapper(null) {
            override fun getFilesDir() = folder

            override fun getNoBackupFilesDir() = folder

            override fun getCacheDir() = folder

            override fun getApplicationContext() = this

            // Taken by the stores as they are made, and asked nothing here.
            override fun getContentResolver(): ContentResolver? = null
        }

    private fun <T> never(): Lazy<T> = Lazy { error("not asked for here") }

    // For a part that takes one and does not call it here.
    private inline fun <reified T> unused(): T =
        T::class.java.cast(
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> error("unused") },
        )!!

    private fun reducedState(folder: File): ReducedState {
        val record = EndRecordFile(folder)
        repeat(2) { record.add(End(1_000, 1_000, "error", "sending", appVersion = 7, bootCount = 1)) }
        return ReducedState(record, { 1_000 }, 7, { 1 }, { 1_000 })
    }

    private fun alerts(
        world: SendWorld,
        reduced: ReducedState,
    ) = AlertModule.alertSet(
        context = context(world.folderRoot),
        state = FakeAlertStateFile(),
        store = FakeReceiveStore(),
        pictures = unused<PictureStore>(),
        held = FakeHeldFiles(),
        memory = AlertMemory(),
        reduced = reduced,
        port = world.radio,
        sender = never(),
        databases = never(),
        failed = never(),
        app = CoroutineScope(Dispatchers.Unconfined),
        wrapper = Optional.empty(),
    )

    @Test
    fun aStartTellsWhatAnEndedProcessLeftOfATypedAnswer() =
        ReplyRig().use { rig ->
            rig.makeKey()
            rig.add()
            rig.world.atParts = { rig.world.dieAt = rig.world.points + 1 }
            runCatching { rig.reply() }
            rig.world.atParts = {}
            rig.restart()
            val work =
                StartModule.startWork(
                    held = never(),
                    reserve = ReserveFile(File(rig.world.folderRoot, "reserve")),
                    access =
                        object : SmsAccess {
                            override fun isReady() = true
                        },
                    data = never(),
                    keeper = never(),
                    clock = never(),
                    floor = never(),
                    missed = never(),
                    sender = { rig.world.sender },
                    reply = { rig.action },
                    pictures = never(),
                    codes = never(),
                    storage = never(),
                    long = never(),
                )

            runBlocking { work.run(StartStepName.SENDS) }

            assertEquals(listOf(Said.UNSENT), rig.said)
        }

    // The application counts a leaving on the one it is given; a sender with another would send all the same. The
    // picture sender has none of its own: it goes by that of the sender it is made with.
    @Test
    fun theApplicationAndTheSenderCountLeavingsInOnePlace() =
        SendWorld().use { world ->
            val departures = SendModule.departures()
            val sender =
                SendModule.sender(
                    databases = world.databasesThere,
                    store = world.store,
                    messages = SentRowsStore(world.store),
                    port = world.radio,
                    access = unused(),
                    results = world.recorder,
                    settings = unused(),
                    timer = SendModule.undoTimer(CoroutineScope(Dispatchers.Unconfined)),
                    notes = DraftNotes(world.folderRoot),
                    keys = world.draftKeys,
                    lock = SendLock(),
                    departures = departures,
                    numbers = KnownNumbers(FakePhoneState()),
                    files = SendFiles(world.folderRoot),
                )

            assertSame(departures, sender.departures)
            val maker = SendModule::class.java.getMethod("departures")
            assertTrue("one in the process", maker.isAnnotationPresent(Singleton::class.java))
        }

    @Test
    fun aSendThatFailsLaterReachesTheAlerts() =
        SendWorld().use { world ->
            val alerts = FakeMessageAlerts()
            val folder = world.folderRoot
            val results =
                SendModule.results(
                    context = context(folder),
                    databases = world.databasesThere,
                    store = world.store,
                    messages = SentRowsStore(world.store),
                    port = world.radio,
                    lock = SendLock(),
                    pictures = PictureRows(unused<PictureSendStore>(), world.databasesThere, SendFiles(folder)),
                    failed = world.newFailedSends(alerts),
                )
            world.draft(TEXT, CHAT)
            runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }
            val address =
                world.radio.handOvers
                    .single()
                    .sent
                    .single()

            runBlocking { results.result(address, 1, null) }

            assertEquals(listOf(ProblemKind.UNSENT), alerts.problems.map { it.kind })
        }

    @Test
    fun theAlertsGoByTheReducedState() =
        SendWorld().use { world ->
            val reduced = reducedState(world.folderRoot)
            val set = alerts(world, reduced)

            assertEquals(true, set.isReduced())
            reduced.tryAgain()
            assertEquals(false, set.isReduced())
        }

    @Test
    fun aTypedAnswerIsSentFromAnAlert() = assertEquals(listOf(ASKED_BY), handedOverForAnAnswer(isReduced = false))

    @Test
    fun inTheReducedStateATypedAnswerIsKeptAndNotSent() =
        assertEquals(emptyList<String>(), handedOverForAnAnswer(isReduced = true))

    // With settings that let an alert send, so that the reduced state alone can hold the answer back.
    private fun handedOverForAnAnswer(isReduced: Boolean) =
        ReplyRig().use { rig ->
            rig.makeKey()
            rig.add()
            val world = rig.world
            val folder = world.folderRoot
            val reduced = reducedState(folder)
            if (!isReduced) reduced.tryAgain()
            val action =
                SendModule.replyAction(
                    context = context(folder),
                    sender = world.sender,
                    messages = rig.incoming,
                    port = world.radio,
                    keys = world.draftKeys,
                    journal = world.journal("quick_replies"),
                    notices = unused(),
                    read =
                        ReadAction(
                            rig.incoming,
                            object : SmsAccess {
                                override fun isReady() = false
                            },
                        ),
                    alerts = alerts(world, reduced),
                    state = FakeAlertStateFile(AlertState()),
                    reduced = reduced,
                )

            runBlocking { action.reply(rig.want()) }

            rig.addresses()
        }

    // A picture send whose print differs from the row's, which only this phone's number explains.
    @Test
    fun theSenderForgetsByThePhonesNumbersAndRemovesTheFiles() =
        SendWorld().use { world ->
            val folder = world.folderRoot
            val file = File(folder, "made-up.pdu").apply { writeText("made up") }
            val message =
                storedMms(
                    id = 7,
                    parties = listOf(Party(PartyRole.TO, CHAT), Party(PartyRole.TO, OWN)),
                    box = MessageBox.FAILED,
                )
            val phoneState = FakePhoneState()
            runBlocking {
                phoneState.update { it.copy(ownNumbers = mapOf(1 to OWN)) }
                world.dao.insertOperation(OperationRow(1, OperationType.SEND, OperationState.FAILED, "x", 0, 0))
                world.dao.insertSend(
                    SendRow(
                        id = 1,
                        operationId = 1,
                        chatKey = CHAT,
                        recipient = CHAT,
                        kind = MessageKind.MMS,
                        providerId = 7,
                        fingerprint = "made up",
                        exactPrint = "with this phone",
                        body = null,
                        messageDateMs = message.dateMs,
                        simSlot = null,
                        simSubId = null,
                        state = SendState.FAILED,
                        pduFile = file.name,
                    ),
                )
            }
            val sender =
                SendModule.sender(
                    databases = world.databasesThere,
                    store = world.store,
                    messages =
                        object : MessageStore by FakeMessageStore() {
                            override suspend fun read(refs: Collection<MessageRef>) = StoreAnswer.Rows(listOf(message))
                        },
                    port = world.radio,
                    access = unused(),
                    results = world.recorder,
                    settings = unused(),
                    timer = SendModule.undoTimer(CoroutineScope(Dispatchers.Unconfined)),
                    notes = DraftNotes(folder),
                    keys = world.draftKeys,
                    lock = SendLock(),
                    departures = Departures(),
                    numbers = KnownNumbers(phoneState),
                    files = SendFiles(folder),
                )
            val print = printsOf(message, OwnNumbers(listOf(OWN))).exact

            assertEquals(Forgotten.FORGOTTEN, runBlocking { sender.forget(message.ref, print) })
            assertFalse(file.exists())
        }

    @Test
    fun aDownloadAsksWhatIsBeingDeleted() =
        SendWorld().use { world ->
            val message = storedMms(7, dateMs = 1_000)
            val print = printsOf(message, OwnNumbers()).exact
            val store = FakeMessageStore()
            store.add(message)
            runBlocking {
                world.dao.insertOperation(
                    OperationRow(1, OperationType.DELETE_FOREVER, OperationState.RUNNING, "x", 0, 0),
                )
                world.databasesThere.requireUser { database ->
                    database.useWriterConnection { connection ->
                        connection.usePrepared(
                            "INSERT INTO delete_item (operation_id, decision_id, kind, provider_id, " +
                                "exact_print, automatic, bin_at, started, done) " +
                                "VALUES (1, 1, 'MMS', 7, '$print', 0, NULL, 0, 0)",
                        ) { it.step() }
                    }
                }
            }
            val downloader =
                PictureModule.downloader(
                    memory = AlertMemory(),
                    context = context(world.folderRoot),
                    databases = world.databasesThere,
                    pictures = unused(),
                    messages = store,
                    access = unused(),
                    receiving = unused(),
                    settings = unused(),
                    writerLock = WriterLock(),
                    numbers = KnownNumbers(FakePhoneState()),
                    catchUp = never(),
                    sync = never(),
                    wrapper = Optional.empty(),
                )
            // Nothing public asks it from outside a download, so the part it was given is read.
            val field = Downloader::class.java.getDeclaredField("parts").apply { isAccessible = true }
            val parts = field.get(downloader) as DownloadParts

            assertTrue(runBlocking { parts.isBeingDeleted(7) })

            // The id was given to another message meanwhile: that one is fetched.
            store.replace(message.ref, storedMms(7, dateMs = 9_000_000))
            assertFalse(runBlocking { parts.isBeingDeleted(7) })
        }

    private companion object {
        const val OWN = "+910000000009"
    }
}
