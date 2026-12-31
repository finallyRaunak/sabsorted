// An answer typed into an alert, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.messaging.alert.ReplyRig
import org.junit.Rule
import org.junit.Test

private const val OTHERS_FILES = "user.db"

/** user.db, and open_replies until the answer is sent or kept. */
private fun mayHold(file: String) =
    if (file.startsWith(OTHERS_FILES) || file.startsWith("open_replies")) EVERY_MARK else emptySet()

class AnswerPrivacyTest {
    @get:Rule
    internal val watch = Watch()

    private fun everyWay(
        name: String,
        arrange: (ReplyRig) -> Unit = {},
    ) = sweep { trip ->
        ReplyRig().use { rig ->
            rig.add(sender = MARK_NUMBER)
            rig.makeKey()
            arrange(rig)
            rig.world.meanwhile = { trip.step() }
            rig.incoming.onCall = { trip.step() }
            val want = rig.want(text = MARK_ALL, chat = MARK_NUMBER)
            watch.look("toString: want", want)
            watch.leaving(name) { rig.reply(want) }
            watch.files(name, rig.world.folderRoot, ::mayHold)
            trip.isArmed = false
            rig.restart()
            trip.isArmed = true
            watch.leaving("$name, next start") { rig.recover() }
            trip.isArmed = false
            watch.files("$name, next start", rig.world.folderRoot, ::mayHold)
            rig.dismissed.forEach { watch.look("alert tag: $name", it) }
            rig.refreshed.forEach { watch.look("alert tag: $name", it) }
        }
    }

    @Test
    fun `an answer that is sent`() = everyWay("answer")

    @Test
    fun `an answer that is kept, as the app lock is on`() =
        everyWay("answer, locked") { it.privacy = it.privacy.copy(appLock = true) }
}
