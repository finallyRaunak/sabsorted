package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OTP = "123456 is your OTP to sign in. Do not share it."

/** A code in a fetched message whose notice made no sound: heard once, and at once. */
class DownloadCodeTest {
    private val world = DownloadWorld()

    @After
    fun close() = world.close()

    private fun DownloadWorld.mutedAndShown() {
        val key = KeyMaker(NoNumbers, OwnNumbers()).senderKey(LAB_SENDER, null)!!.value
        state.state = AlertState(muted = setOf(key))
        val notice = notice(isSeen = false)
        val atMs = now / 1_000 * 1_000
        alertNotice(notice, atMs, AlertWay.SILENT)
        fetch(notice)
    }

    private fun DownloadWorld.sounds() = alerts.posted.drop(1).count { it.way == AlertWay.SOUND }

    @Test
    fun endingAfterTheSoundDoesNotSoundAgain() {
        var point = 0
        do {
            point++
            val isDead =
                DownloadWorld().use {
                    it.mutedAndShown()
                    it.dieAt = it.points + point
                    val dead = runCatching { it.answer(textMessage(OTP)) }.isFailure
                    it.restart()
                    repeat(3) { _ -> it.recover() }
                    assertEquals("at $point", 1, it.sounds())
                    dead
                }
        } while (isDead)
    }

    @Test
    fun endingBetweenTheNewAlertAndTheRemovalOfTheOldLeavesOneAlert() {
        world.mutedAndShown()
        val old =
            world.alerts.posted
                .single()
                .key
        // The new alert is up as the process ends.
        world.alerts.onPost = {
            world.alerts.listed.add(it.key.tag)
            throw Killed()
        }
        runCatching { world.answer(textMessage(OTP)) }
        world.alerts.onPost = {}
        val new =
            world.alerts.posted
                .last()
                .key

        world.restart()
        world.recover()

        assertTrue(world.alerts.isShowing(new))
        assertFalse("the notice's alert stays", world.alerts.isShowing(old))
        assertEquals(1, world.sounds())
    }

    @Test
    fun aCodeSoundsAfterARestartThoughTheMessageCannotBeRead() {
        var point = 0
        do {
            point++
            val isDead =
                DownloadWorld().use {
                    it.mutedAndShown()
                    it.dieAt = it.points + point
                    val dead = runCatching { it.answer(textMessage(OTP)) }.isFailure
                    it.restart()
                    it.messages.failsRead = true
                    it.recover()
                    assertEquals("at $point", 1, it.sounds())
                    dead
                }
        } while (isDead)
    }

    @Test
    fun aCodeSoundsAtOnceWhereTheNotesCannotBeMoved() {
        world.mutedAndShown()
        world.messages.failsReadAt = true

        world.answer(textMessage(OTP))

        assertEquals(1, world.sounds())
        assertEquals(DownloadState.MMS_UNSAVED, world.row().state)
        assertEquals(1, world.notices().size)
        world.messages.failsReadAt = false
        world.recover()
        world.assertDone()
        assertEquals(1, world.sounds())
    }

    @Test
    fun aCodeSoundsAtOnceWhereTheNewMessageCannotBeRead() {
        world.mutedAndShown()
        world.messages.failsRead = true

        world.answer(textMessage(OTP))

        assertEquals(1, world.sounds())
        world.messages.failsRead = false
        world.recover()
        world.assertDone()
        assertEquals(1, world.sounds())
    }
}
