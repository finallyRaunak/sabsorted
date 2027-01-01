package com.itoolverse.sabsorted.di

import android.content.Context
import android.content.ContextWrapper
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.FakePhoneState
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
import com.itoolverse.sabsorted.messaging.mms.PictureRows
import com.itoolverse.sabsorted.messaging.mms.SendFiles
import com.itoolverse.sabsorted.messaging.receive.AlertMemory
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StartStepName
import com.itoolverse.sabsorted.messaging.send.CHAT
import com.itoolverse.sabsorted.messaging.send.DraftNotes
import com.itoolverse.sabsorted.messaging.send.SendWorld
import com.itoolverse.sabsorted.messaging.send.TEXT
import com.itoolverse.sabsorted.messaging.send.boxRead
import com.itoolverse.sabsorted.messaging.send.fromBox
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
}
