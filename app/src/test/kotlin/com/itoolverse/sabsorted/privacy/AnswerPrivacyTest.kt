// An answer typed into an alert, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.messaging.alert.ReplyRig
import com.itoolverse.sabsorted.messaging.send.toUriString
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AnswerPrivacyTest {
    @get:Rule
    internal val watch = Watch()

    private fun everyWay(
        name: String,
        atLeast: Int,
        reached: (ReplyRig) -> Boolean,
        arrange: (ReplyRig) -> Unit = {},
    ) = watch.sweep(atLeast) { trip ->
        ReplyRig().use { rig ->
            val failed = NotedProblems()
            rig.add(sender = MARK_NUMBER)
            rig.makeKey()
            arrange(rig)
            rig.world.newFailedSends(failed)
            rig.world.meanwhile = { trip.step() }
            rig.incoming.onCall = { trip.step() }
            watch.always { path ->
                rig.world.radio.handOvers.flatMap { it.sent + it.delivered.orEmpty() }.forEach {
                    watch.look("request address: $path", it.toUriString())
                }
                rig.world.work.asked
                    .forEach { (job, request) -> watch.work(path, job, request) }
                (rig.dismissed + rig.refreshed).forEach { watch.look("alert tag: $path", it) }
                watch.alerts(path, emptyList(), failed.chats, failed.keys.filter { it.id >= 0 })
            }
            val want = rig.want(text = MARK_ALL, chat = MARK_NUMBER)
            watch.look("toString: want", want)
            watch.leaving(name, mayPass = true) { rig.reply(want) }
            trip.isArmed = false
            if (!trip.isHit) assertTrue("$name did not get there", reached(rig))
            rig.restart()
            rig.world.newFailedSends(failed)
            trip.isArmed = true
            watch.leaving("$name, next start", mayPass = true) { rig.recover() }
        }
    }

    @Test
    fun `an answer that is sent`() = everyWay("answer", 23, { it.addresses().size == 1 })

    @Test
    fun `an answer that is kept, as the app lock is on`() =
        everyWay("answer, locked", 15, { it.addresses().isEmpty() && it.isKept(MARK_ALL) }) {
            it.privacy = it.privacy.copy(appLock = true)
        }
}
