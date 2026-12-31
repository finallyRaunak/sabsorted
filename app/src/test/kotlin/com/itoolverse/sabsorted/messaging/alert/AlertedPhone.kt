package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.send.AlertReplyNotices
import com.itoolverse.sabsorted.messaging.send.FailedSends
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import kotlinx.coroutines.runBlocking

/**
 * A [ReplyRig] with the alerts of the app behind its notices and its sends. What shows outlives the process, as
 * on Android: each alert with whether it said "Not sent" for sure when it was posted.
 */
internal class AlertedPhone : AutoCloseable {
    val rig = ReplyRig()
    val world = rig.world
    val shown = LinkedHashMap<String, Boolean>()

    /** The sends the person has been told of: not sent, not sure, or waiting for a SIM. */
    val told = HashSet<Long>()

    private lateinit var failed: FailedSends

    private val recorded =
        object : MessageAlerts by FakeMessageAlerts() {
            override fun problem(
                key: AlertKey.Problem,
                chatKey: String?,
            ) {
                world.point()
                shown[key.tag] = failed.isSendSure(key)
                told += key.id
                world.point()
            }

            override fun remove(key: AlertKey) {
                world.point()
                shown -= key.tag
                world.point()
            }
        }

    init {
        rig.noticesOf = {
            failed = world.newFailedSends(recorded)
            AlertReplyNotices(failed) {}
        }
        rig.renew()
    }

    /** A new process, and what it does at its start. */
    fun start() {
        rig.restart()
        recover()
    }

    fun recover() {
        runBlocking { world.sender.recover() }
        rig.recover()
    }

    fun retry(send: SendRow) = runBlocking { world.sender.retry(send.id, 1, send.attempt) }

    fun accept(index: Int) = world.answer(index, RESULT_ACCEPTED)

    fun look() = runBlocking { failed.look() }

    override fun close() = rig.close()
}
