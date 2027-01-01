package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import com.itoolverse.sabsorted.messaging.hand.EndRecordFile
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.mms.Pictures
import com.itoolverse.sabsorted.messaging.send.Reply
import com.itoolverse.sabsorted.messaging.send.ResultAddress
import com.itoolverse.sabsorted.messaging.send.Sending
import com.itoolverse.sabsorted.messaging.send.SimAnswer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException

/** Thrown at every step once the process has ended, so that nothing more is written. */
internal class Ended : Error()

private object NoSending : Sending {
    override suspend fun reply(reply: Reply) = error("unused")

    override suspend fun simFor(chatKey: String): SimAnswer = SimAnswer.Ask

    override suspend fun result(
        address: ResultAddress,
        code: Int,
        error: Int?,
    ) = Unit

    override suspend fun delivery(
        address: ResultAddress,
        status: Int,
    ) = Unit

    override suspend fun recover() = Unit
}

private object NoPictures : Pictures {
    override suspend fun recover() = Unit

    override suspend fun fetch(
        notice: MessageRef,
        byPerson: Boolean,
    ) = Unit
}

/**
 * The phone of [world] with the real receive path, start and checks over it, and processes that can end at any
 * step. What the store, the files and Android's notifications hold stays; what a process kept in memory does not.
 */
internal class AlertLife(
    val world: CheckWorld,
    private val folder: File,
) {
    /** Steps left before the process ends; -1 while none is to. */
    var stepsLeft = -1
    var deaths = 0
        private set

    /** Called as a process ends, before the next one is there. */
    var onEnd: () -> Unit = {}

    val index = FakeIndex(world)
    private var process = Process()

    init {
        world.store.onCall = { step() }
        world.alerts.onPost = { step() }
    }

    fun step() {
        if (stepsLeft == 0) throw Ended()
        if (stepsLeft > 0) stepsLeft--
    }

    private val floor =
        object : AlertFloor by world.floor {
            override fun lowerTo(ms: Long) {
                step()
                world.floor.lowerTo(ms)
            }

            override fun startAt(ms: Long) {
                step()
                world.floor.startAt(ms)
            }
        }

    private val held =
        object : HeldFiles by world.held {
            override fun hold(message: HeldMessage) = step().let { world.held.hold(message) }

            override fun markTried(id: String) = step().let { world.held.markTried(id) }

            override fun markStored(id: String) = step().let { world.held.markStored(id) }

            override fun markAlerted(
                id: String,
                alerted: Boolean,
            ) = step().let { world.held.markAlerted(id, alerted) }

            override fun delete(id: String) = step().let { world.held.delete(id) }
        }

    private inner class Process :
        ReceiveParts,
        AfterReceive {
        val inHand = InHand()
        private val holdMemory = HoldMemory()
        private val alertMemory = AlertMemory()
        private val alerts: MessageAlerts =
            RecordedAlerts(world.alerts, alertMemory) { key ->
                runBlocking { index.setAlerted(key.ref, key.arrivedMs) }
            }
        private val reduced = ReducedState(EndRecordFile(File(folder, "ends")), { world.now }, 7, { 1 }, { 1 })
        val receiver =
            Receiver(
                parts = this,
                reader = textReader,
                afterReceive = { this },
                elapsed = { world.elapsed },
                memory = ReceiveMemory(ArrivalClock { world.now }, Deliveries()),
            )

        override fun receiveStore(): ReceiveStore = world.store

        override fun heldFiles(): HeldFiles = held

        override fun alertFloor(): AlertFloor = floor

        override fun alertStateFile() = world.state

        override fun messageAlerts(): MessageAlerts = alerts

        override fun messageSorter() = world.messageSorter()

        override fun numberFormatter() = world.numberFormatter()

        private val checked =
            CheckedPhone(world.access, world.phoneState, OWN_PACKAGE, { world.now }, { world.elapsed }, { 1 })

        private val lateCodes: LateCodes =
            LateCodes(
                this,
                inHand,
                checked,
                index,
                index::read,
                alertMemory,
                holdMemory = holdMemory,
                unsavedWaitMs = 0,
            )

        private val updates =
            AlertUpdates(this, inHand, checked, { index.sortedAs(it) }, index::read, unsavedWaitMs = 0)

        suspend fun sorted(refs: List<MessageRef>) {
            if (refs.isEmpty()) return
            lateCodes.run(refs)
            updates.run(refs)
        }

        private val retries = {
            HoldRetry(
                parts = this,
                receiver = receiver,
                inHand = inHand,
                notices = { world.notices },
                reader = textReader,
                appVersion = 7,
                access = world.access,
                memory = holdMemory,
            ).run()
            Unit
        }

        private val work =
            AppStartWork(
                StartCalls(retries, {}, { sorted(index.sort()) }, {}, { sorted(index.sort()) }),
                {
                    ClockWatch(
                        world.phoneState,
                        File(folder, "noted"),
                        { HighestIds(world.highestSms(), 0) },
                        { world.now },
                        { world.elapsed },
                        { 1 },
                        // No wait for the disk, for a test that writes thousands of times.
                        FullDisk().apply { isFast = true },
                    )
                },
                { FloorKeeper({ floor }, { world.store }, world.phoneState, world.access, OWN_PACKAGE) { world.now } },
                {
                    MissedAlerts(
                        this,
                        inHand,
                        checked,
                        { world.notices },
                        { index.sortedAs(it) },
                        memory = holdMemory,
                        unsavedWaitMs = 0,
                    )
                },
                { NoSending },
                { NoPictures },
                { lateCodes },
                { StorageWatch({ Long.MAX_VALUE }, File(folder, "low"), { alerts }, world.access) },
            )

        val start =
            MessagingStart(reduced, { sorted(index.sort(listOf(it))) }, {}) {
                step()
                work.run(it)
            }

        override fun run(ref: MessageRef?) =
            runBlocking {
                ref?.let { CreatorCheck({ world.store }, world.phoneState, OWN_PACKAGE).check(it) }
                start.received(ref)
            }
    }

    /** Runs [work] in the process as it is, which may end at one of its steps. A new one then takes its place. */
    private fun inProcess(work: Process.() -> Unit) {
        try {
            process.work()
        } catch (expected: Ended) {
            // Ended.
        } catch (expected: IOException) {
            // Ended in a file.
        }
        if (stepsLeft == 0) {
            deaths++
            restart()
        }
    }

    fun restart() {
        stepsLeft = -1
        onEnd()
        process = Process()
    }

    /** A message delivered to the SMS app. */
    fun deliver(
        body: String,
        sender: String = SENDER,
    ) = inProcess {
        val hand = inHand.take()
        receiver.deliver(sms(body, sender), hand)
    }

    fun start(reason: StartReason = StartReason.PROCESS) = inProcess { runBlocking { start.run(reason) } }

    fun isFirstTimeOver() = runBlocking { world.phoneState.state.first() }.hadRole

    fun muteSender() {
        val key = AlertState().senderKeyOf(SENDER, null, world.numberFormatter())!!
        world.state.state = AlertState(muted = setOf(key))
    }

    /** The data layer sees what is in the store, as it does soon after a change. */
    fun sync() = inProcess { runBlocking { sorted(index.sort()) } }

    /** The person swipes every alert away. */
    fun dismiss() = world.alerts.listed.clear()

    fun heldNotAlerted(sms: NewSms) = world.held.hold(HeldMessage.Sms(sms))
}
