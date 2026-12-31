package com.itoolverse.sabsorted

import android.app.Activity
import com.itoolverse.sabsorted.di.SendModule
import com.itoolverse.sabsorted.messaging.mms.PictureChoices
import com.itoolverse.sabsorted.messaging.mms.PictureSender
import com.itoolverse.sabsorted.messaging.mms.PictureWorld
import com.itoolverse.sabsorted.messaging.mms.attachmentsOf
import com.itoolverse.sabsorted.messaging.send.CHAT
import com.itoolverse.sabsorted.messaging.send.Departures
import com.itoolverse.sabsorted.messaging.send.SendWorld
import com.itoolverse.sabsorted.messaging.send.TEXT
import com.itoolverse.sabsorted.messaging.send.UNDO_MS
import com.itoolverse.sabsorted.messaging.send.fromBox
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.CoroutineContext

private class Screen(
    private val isTurning: Boolean = false,
) : Activity() {
    override fun isChangingConfigurations() = isTurning
}

/** "Leaving the app during undo sends nothing and keeps a draft." */
@OptIn(ExperimentalCoroutinesApi::class)
class AppWatchTest {
    private var left = 0
    private val watch = ScreensWatch { left++ }

    @Test
    fun theLastScreenStoppedIsLeavingTheAppOnce() {
        val screen = Screen()
        watch.onActivityStarted(screen)
        watch.onActivityStopped(screen)

        assertEquals(1, left)
    }

    @Test
    fun turningThePhoneIsNotLeaving() {
        val old = Screen(isTurning = true)
        watch.onActivityStarted(old)
        watch.onActivityStopped(old)
        watch.onActivityStarted(Screen())

        assertEquals(0, left)
    }

    @Test
    fun oneOfTwoScreensClosedIsNotLeaving() {
        val first = Screen()
        val second = Screen()
        watch.onActivityStarted(first)
        watch.onActivityStarted(second)
        watch.onActivityStopped(second)

        assertEquals(0, left)

        watch.onActivityStopped(first)

        assertEquals(1, left)
    }

    // The app's own timer, on the test's clock.
    private val app = SupervisorJob()

    private fun TestScope.timed(world: SendWorld) {
        world.undoTimer = SendModule.undoTimer(CoroutineScope(coroutineContext + app))
    }

    // What the timer started ends on the database's own threads, so it is waited for.
    private suspend fun TestScope.passUndoTime(world: SendWorld) {
        world.radio.elapsed += UNDO_MS
        advanceTimeBy(UNDO_MS)
        runCurrent()
        app.children.toList().joinAll()
    }

    // Stops the only screen, with the watch calling what the application calls.
    private suspend fun TestScope.leave(work: suspend () -> Unit) {
        var leaving: Job? = null
        val screens = ScreensWatch { leaving = launch { work() } }
        val screen = Screen()
        screens.onActivityStarted(screen)
        screens.onActivityStopped(screen)
        checkNotNull(leaving).join()
    }

    private fun smsInUndo(world: SendWorld) {
        world.undoMs = UNDO_MS
        world.draft(TEXT, CHAT)
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }
    }

    @Test
    fun anSmsLeftDuringItsUndoTimeIsNotSentAndIsADraftAgain() =
        runTest {
            SendWorld().use { world ->
                timed(world)
                smsInUndo(world)

                leave { world.sender.leftTheApp() }
                passUndoTime(world)

                assertEquals(0, world.radio.handOvers.size)
                assertEquals(TEXT, world.draftText())
            }
        }

    // So that the one above cannot pass for a timer that never fires.
    @Test
    fun anSmsNotLeftIsSentWhenItsUndoTimeEnds() =
        runTest {
            SendWorld().use { world ->
                timed(world)
                smsInUndo(world)

                passUndoTime(world)

                assertEquals(1, world.radio.handOvers.size)
            }
        }

    // Holds back what is handed to it until [open].
    private class Held : CoroutineDispatcher() {
        private val queued = ArrayDeque<Runnable>()
        private var isOpen = false

        @Synchronized
        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            if (isOpen) Dispatchers.Default.dispatch(context, block) else queued += block
        }

        @Synchronized
        fun open() {
            isOpen = true
            while (queued.isNotEmpty()) Dispatchers.Default.dispatch(Dispatchers.Default, queued.removeFirst())
        }
    }

    // The last screen stops, the undo time ends, and only then does the giving back get to run.
    private fun leftJustBeforeTheTimerEnds(
        world: SendWorld,
        departures: Departures,
        pictures: () -> PictureSender,
    ) {
        val held = Held()
        val cleanup = SupervisorJob()
        val screens =
            ScreensWatch {
                leaveTheApp(departures, CoroutineScope(held + cleanup), { world.sender }, pictures)
            }
        val screen = Screen()
        screens.onActivityStarted(screen)
        screens.onActivityStopped(screen)

        world.fire()
        held.open()
        runBlocking { cleanup.children.toList().joinAll() }
    }

    @Test
    fun anSmsIsNotSentByATimerThatEndsBeforeTheCleanupRuns() {
        SendWorld().use { world ->
            smsInUndo(world)

            leftJustBeforeTheTimerEnds(world, world.sender.departures) { error("no pictures") }

            assertEquals(0, world.radio.handOvers.size)
            assertEquals(TEXT, world.draftText())
            assertEquals(emptyList<Any>(), world.states())
        }
    }

    @Test
    fun aPictureMessageIsNotSentByATimerThatEndsBeforeTheCleanupRuns() {
        PictureWorld().use { phone ->
            pictureInUndo(phone)

            leftJustBeforeTheTimerEnds(phone.world, phone.world.sender.departures) { phone.sender }

            assertEquals(emptyList<Any>(), phone.given)
            assertEquals("made up words", phone.draftRow()?.body)
            assertEquals(emptyList<Any>(), phone.sends())
        }
    }

    private fun pictureInUndo(phone: PictureWorld) {
        phone.choices = PictureChoices(undoMs = UNDO_MS)
        phone.draft("made up words")
        phone.attach(name = "one.jpg")
        phone.send()
    }

    @Test
    fun aPictureMessageLeftDuringItsUndoTimeIsNotSentAndIsADraftAgain() =
        runTest {
            PictureWorld().use { phone ->
                timed(phone.world)
                pictureInUndo(phone)

                leave {
                    phone.world.sender.leftTheApp()
                    phone.sender.leftTheApp()
                }
                passUndoTime(phone.world)

                assertEquals(emptyList<Any>(), phone.given)
                val draft = checkNotNull(phone.draftRow())
                assertEquals("made up words", draft.body)
                assertEquals(listOf("one.jpg"), attachmentsOf(draft.attachmentFiles).map { it.label })
            }
        }

    @Test
    fun aPictureMessageNotLeftIsSentWhenItsUndoTimeEnds() =
        runTest {
            PictureWorld().use { phone ->
                timed(phone.world)
                pictureInUndo(phone)

                passUndoTime(phone.world)

                assertEquals(1, phone.given.size)
            }
        }
}
