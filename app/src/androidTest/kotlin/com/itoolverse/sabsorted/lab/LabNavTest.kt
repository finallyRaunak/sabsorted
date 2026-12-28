// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.lab.nav.LabChatActions
import com.itoolverse.sabsorted.lab.nav.LabChatState
import com.itoolverse.sabsorted.lab.nav.LabListState
import com.itoolverse.sabsorted.lab.nav.LabNavActivity
import com.itoolverse.sabsorted.lab.nav.LabNavChatScreen
import com.itoolverse.sabsorted.lab.nav.LabNavInstance
import com.itoolverse.sabsorted.lab.nav.LabNavListScreen
import com.itoolverse.sabsorted.lab.nav.LabNavProbe
import com.itoolverse.sabsorted.lab.nav.LabRecents
import com.itoolverse.sabsorted.lab.nav.labNavIntent
import com.itoolverse.sabsorted.lab.nav.labNavPendingIntent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MILLIS = 10_000L

/** Made up, and unlike anything else in a saved state, so that it can be searched for. */
private const val TYPED = "zqxdraft"

/**
 * Navigation 3 on a device: links, back, recreation and ViewModels. The end of the process is not
 * here, since it takes the tests with it: scripts/lab/nav.py does that. No SMS role is needed.
 */
@RunWith(AndroidJUnit4::class)
class LabNavTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<LabNavActivity>? = null

    @Before
    fun forget() {
        context
            .getSharedPreferences("lab_nav", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        LabNavProbe.made.clear()
        LabNavProbe.cleared.clear()
    }

    @After
    fun close() {
        scenario?.close()
        context
            .getSharedPreferences("lab_nav", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun linkOpensTheMessageWithTheChatAndListBehindIt() {
        openMessage(chat = 3, message = 8)
        shows("lab_nav_message_title_text", context.getString(R.string.lab_nav_message_title, 8L, 3L))

        back()
        shows("lab_nav_chat_title_text", chatTitle(3))
        back()
        await("lab_nav_list_title_text")
    }

    @Test
    fun badLinkEndsAtTheList() {
        open(labNavIntent(context, chatId = -4, messageId = Long.MAX_VALUE))

        await("lab_nav_list_title_text")
    }

    @Test
    fun badLinkArrivingAtAnOpenChatEndsAtTheList() {
        open(labNavIntent(context, chatId = 3))
        awaitChat(3)

        link(labNavIntent(context, chatId = -4)) { await("lab_nav_list_title_text") }
    }

    @Test
    fun aLinkIsNotLostToARecreationBeforeItIsShown() {
        open(labNavIntent(context, chatId = 1))
        awaitChat(1)

        link(
            send = {
                // Both in one turn of the main thread, so that no frame shows the link in between.
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, labNavIntent(context, 2, 5))
                it.recreate()
            },
        ) { shows("lab_nav_message_title_text", context.getString(R.string.lab_nav_message_title, 5L, 2L)) }
    }

    /**
     * The screens alone, under a lifecycle held where NavDisplay holds an entry that is animating
     * out. A paused activity would not do: the Compose test rule no longer sees its screens.
     */
    @Test
    fun aTapOnAScreenThatIsNotResumedDoesNothing() {
        val taps = mutableListOf<String>()
        val entry =
            object : LifecycleOwner {
                val registry = LifecycleRegistry.createUnsafe(this)
                override val lifecycle: Lifecycle get() = registry
            }
        entry.registry.currentState = Lifecycle.State.STARTED

        ActivityScenario.launch(ComponentActivity::class.java).use { host ->
            host.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides entry) {
                        Column {
                            LabNavChatScreen(
                                LabChatState(chatId = 1, model = 1, typedHere = 0, draft = ""),
                                Modifier.weight(1f),
                                LabChatActions(
                                    openMessage = { taps += "message $it" },
                                    openNextChat = { taps += "next" },
                                ),
                            )
                            LabNavListScreen(
                                LabListState(model = 2, recents = LabRecents(), canHidePicture = false),
                                Modifier.weight(1f),
                                onOpen = { taps += "chat $it" },
                            )
                        }
                    }
                }
            }
            val buttons =
                listOf("lab_nav_chat_message_2_button", "lab_nav_chat_next_button", "lab_nav_list_chat_3_button")
            await(buttons.first())

            buttons.forEach { compose.onNodeWithTag(it).performScrollTo().performClick() }
            compose.waitForIdle()
            assertEquals(emptyList<String>(), taps)

            // The same buttons do work once resumed, so it was the lifecycle that held them.
            compose.runOnUiThread { entry.registry.currentState = Lifecycle.State.RESUMED }
            buttons.forEach { compose.onNodeWithTag(it).performScrollTo().performClick() }
            compose.waitForIdle()
            assertEquals(listOf("message 2", "next", "chat 3"), taps)
        }
    }

    @Test
    fun linkToAGoneMessageOpensTheChat() {
        open(labNavIntent(context, chatId = 3, messageId = Long.MAX_VALUE))

        shows("lab_nav_chat_title_text", chatTitle(3))
    }

    @Test
    fun secondLinkReplacesTheScreensAndKeepsTheTypedText() {
        open(labNavIntent(context, chatId = 1))
        type(TYPED)

        link(labNavIntent(context, chatId = 2, messageId = 5)) { await("lab_nav_message_title_text") }
        back()
        shows("lab_nav_chat_title_text", chatTitle(2))

        // The screen of chat 1 is gone, and so is what it kept itself. The draft box still has it.
        link(labNavIntent(context, chatId = 1)) { awaitChat(1) }
        compose.onNodeWithTag("lab_nav_chat_input_field").assertTextContains(TYPED)
        shows("lab_nav_chat_typed_text", context.getString(R.string.lab_nav_chat_typed_here, 0))
    }

    @Test
    fun aLinkIntoTheOpenChatKeepsItsViewModel() {
        open(labNavIntent(context, chatId = 1))
        type(TYPED)
        val chat = chatModel(1)

        link(labNavIntent(context, chatId = 1, messageId = 2)) { await("lab_nav_message_title_text") }
        back()

        awaitChat(1)
        shows("lab_nav_chat_typed_text", context.getString(R.string.lab_nav_chat_typed_here, TYPED.length))
        assertEquals(listOf(chat), models(1))
    }

    @Test
    fun alertIntentsForTwoMessagesStayApart() {
        open(labNavIntent(context, chatId = 1))
        await("lab_nav_chat_title_text")
        val alerts = mutableListOf<PendingIntent>()
        requireNotNull(scenario).onActivity {
            alerts += labNavPendingIntent(it, 3, 8)
            alerts += labNavPendingIntent(it, 3, 9)
        }

        assertNotEquals(alerts[0], alerts[1])
        link(send = { send(alerts[0]) }) {
            shows("lab_nav_message_title_text", context.getString(R.string.lab_nav_message_title, 8L, 3L))
        }
    }

    @Test
    fun recreateKeepsTheScreensAndTheTypedText() {
        open(labNavIntent(context, chatId = 3))
        type(TYPED)
        val chat = chatModel(3)
        compose.onNodeWithTag("lab_nav_chat_message_2_button").performScrollTo().performClick()
        await("lab_nav_message_title_text")

        requireNotNull(scenario).recreate()

        await("lab_nav_message_title_text")
        back()
        awaitChat(3)
        compose.onNodeWithTag("lab_nav_chat_input_field").assertTextContains(TYPED)
        shows("lab_nav_chat_typed_text", context.getString(R.string.lab_nav_chat_typed_here, TYPED.length))
        assertEquals(listOf(chat), models(3))
        back()
        await("lab_nav_list_title_text")
    }

    @Test
    fun twoEntriesOfOneScreenHaveTwoViewModelsAndThePoppedOneIsCleared() {
        open(labNavIntent(context, chatId = 1))
        await("lab_nav_chat_title_text")
        val first = chatModel(1)
        compose.onNodeWithTag("lab_nav_chat_next_button").performScrollTo().performClick()
        awaitChat(2)
        val second = chatModel(2)

        assertNotEquals(first.number, second.number)
        assertEquals(emptyList<Int>(), LabNavProbe.cleared.toList())

        back()
        awaitChat(1)
        compose.waitUntil(WAIT_MILLIS) { second.number in LabNavProbe.cleared }
        assertEquals(listOf(second.number), LabNavProbe.cleared.toList())
        shows("lab_nav_chat_model_text", context.getString(R.string.lab_nav_model, first.number))
    }

    @Test
    fun savedStateHoldsTheTypedTextOnceAndInTheDraftBox() {
        open(labNavIntent(context, chatId = 3))
        type(TYPED)
        compose.onNodeWithTag("lab_nav_chat_message_2_button").performScrollTo().performClick()
        await("lab_nav_message_title_text")

        var saved = ByteArray(0)
        requireNotNull(scenario).onActivity {
            val state = Bundle()
            InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(it, state)
            val parcel = Parcel.obtain()
            parcel.writeBundle(state)
            saved = parcel.marshall()
            parcel.recycle()
        }

        // Both ways a string can be written into a parcel.
        assertEquals(1, saved.count(TYPED.toByteArray(Charsets.UTF_16LE)) + saved.count(TYPED.toByteArray()))
        assertEquals(1, saved.count("draft_3".toByteArray(Charsets.UTF_16LE)))
    }

    @Test
    fun secureFlagIsSetKeptAndCleared() {
        open(null)
        await("lab_nav_list_title_text")
        assertEquals(false, secure())

        compose
            .onNodeWithTag("lab_nav_list_secure_switch")
            .performScrollTo()
            .performClick()
            .assertIsOn()
        assertEquals(true, secure())
        requireNotNull(scenario).recreate()
        await("lab_nav_list_title_text")
        assertEquals(true, secure())

        compose
            .onNodeWithTag("lab_nav_list_secure_switch")
            .performScrollTo()
            .performClick()
            .assertIsOff()
        assertEquals(false, secure())
    }

    @Test
    fun recentsPictureSwitchIsOfferedFromAndroid13() {
        open(null)
        await("lab_nav_list_title_text")
        val switch = compose.onNodeWithTag("lab_nav_list_nopicture_switch").performScrollTo()
        switch.performClick()

        // Android offers no way to read the setting back; nav.py looks at recents.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) switch.assertIsOn() else switch.assertIsOff()
        assertEquals(false, secure())
    }

    // What the system does with a tap on an alert. From Android 14 the sender has to allow the start.
    @Suppress("DEPRECATION")
    private fun send(alert: PendingIntent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            alert.send()
        } else {
            val options =
                ActivityOptions
                    .makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            alert.send(options.toBundle())
        }
    }

    private fun open(intent: Intent?) {
        scenario =
            if (intent == null) {
                ActivityScenario.launch(LabNavActivity::class.java)
            } else {
                ActivityScenario.launch(intent)
            }
    }

    private fun openMessage(
        chat: Long,
        message: Long,
    ) {
        open(labNavIntent(context, chat, message))
        await("lab_nav_message_title_text")
    }

    /**
     * A link that arrives while the screen is open. Once [arrival] has seen it, there must still be
     * the one activity in the tasks there were.
     */
    private fun link(
        intent: Intent,
        arrival: () -> Unit,
    ) = link(send = { it.startActivity(intent) }, arrival)

    private fun link(
        send: (LabNavActivity) -> Unit,
        arrival: () -> Unit,
    ) {
        val before = tasks()
        requireNotNull(scenario).onActivity(send)
        compose.waitForIdle()
        arrival()
        assertEquals(1, activities())
        assertEquals(before, tasks())
    }

    // The id of each task of the app. persistentId is the only one Android 8 has.
    @Suppress("DEPRECATION")
    private fun tasks(): List<Int> =
        context
            .getSystemService(ActivityManager::class.java)
            .appTasks
            .mapNotNull { it.taskInfo?.persistentId }
            .sorted()

    private fun await(tag: String) {
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1 }
        compose.waitForIdle()
    }

    /**
     * Waits for the text, not only for the tag: a link arrives later than the call that sends it,
     * and until then the screen it replaces has the same tag.
     */
    private fun shows(
        tag: String,
        text: String,
    ) {
        compose.waitUntil(WAIT_MILLIS) {
            compose.onAllNodes(hasTestTag(tag) and hasTextExactly(text)).fetchSemanticsNodes().size == 1
        }
        await(tag)
        compose.onNodeWithTag(tag).assertTextEquals(text)
    }

    private fun chatTitle(chat: Long) = context.getString(R.string.lab_nav_chat_title, chat)

    private fun awaitChat(chat: Long) = shows("lab_nav_chat_title_text", chatTitle(chat))

    private fun type(text: String) {
        await("lab_nav_chat_input_field")
        compose.onNodeWithTag("lab_nav_chat_input_field").performScrollTo().performTextInput(text)
        compose.waitForIdle()
    }

    private fun keyboardShowing(): Boolean {
        var showing = false
        requireNotNull(scenario).onActivity {
            val insets = ViewCompat.getRootWindowInsets(it.window.decorView)
            showing = insets?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return showing
    }

    // Otherwise Back would only close the keyboard. Not Espresso's closeSoftKeyboard: with animations
    // on it can time out, also with no keyboard there.
    private fun closeKeyboard() {
        if (!keyboardShowing()) return
        requireNotNull(scenario).onActivity {
            WindowCompat.getInsetsController(it.window, it.window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
        compose.waitUntil(WAIT_MILLIS) { !keyboardShowing() }
    }

    private fun back() {
        closeKeyboard()
        Espresso.pressBack()
        compose.waitForIdle()
    }

    private fun models(chat: Long): List<LabNavInstance> =
        LabNavProbe.made.filter { it.chatId == chat && it.messageId == null }

    private fun chatModel(chat: Long): LabNavInstance = models(chat).single()

    private fun secure(): Boolean {
        var flags = 0
        requireNotNull(scenario).onActivity { flags = it.window.attributes.flags }
        return flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    }

    private fun activities(): Int {
        // A second copy of the activity would have made a second list of chats to back into.
        var count = 0
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val monitor =
                ActivityLifecycleMonitorRegistry.getInstance()
            count =
                Stage
                    .values()
                    .filter { it != Stage.DESTROYED }
                    .flatMap { monitor.getActivitiesInStage(it) }
                    .count { it is LabNavActivity }
        }
        return count
    }

    private fun ByteArray.count(wanted: ByteArray): Int =
        (0..size - wanted.size).count { start -> wanted.indices.all { this[start + it] == wanted[it] } }
}
