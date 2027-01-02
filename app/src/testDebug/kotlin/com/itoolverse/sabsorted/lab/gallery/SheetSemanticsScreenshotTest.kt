package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.captureRoboImage
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.ActionSheet
import com.itoolverse.sabsorted.ui.components.ChatMenu
import com.itoolverse.sabsorted.ui.components.ConfirmDialog
import com.itoolverse.sabsorted.ui.components.MenuEntry
import com.itoolverse.sabsorted.ui.components.Room
import com.itoolverse.sabsorted.ui.components.SheetPanel
import com.itoolverse.sabsorted.ui.components.SheetTile
import com.itoolverse.sabsorted.ui.components.SheetTiles
import com.itoolverse.sabsorted.ui.components.SheetTitle
import com.itoolverse.sabsorted.ui.components.SimChoice
import com.itoolverse.sabsorted.ui.components.SimOption
import com.itoolverse.sabsorted.ui.components.TextOnlyButton
import com.itoolverse.sabsorted.ui.components.UndoHost
import com.itoolverse.sabsorted.ui.components.UndoMessage
import com.itoolverse.sabsorted.ui.components.showUndo
import com.itoolverse.sabsorted.ui.components.whole
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** Sheets, the dialog, the menu and the undo message. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class SheetSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var open by mutableStateOf(false)
    private var confirmed = 0
    private var dismissed = 0

    private fun close() {
        open = false
        dismissed++
    }

    private var keyboard: InputModeManager? = null

    private fun sheet() {
        compose.setContent {
            keyboard = LocalInputModeManager.current
            SabSortedTheme {
                TextOnlyButton("Open", { open = true }, testTag = "test_open")
                if (open) {
                    ActionSheet(onDismiss = ::close) { closeSheet ->
                        TextOnlyButton("Close", closeSheet, testTag = "test_close")
                    }
                }
            }
        }
    }

    private fun openSheet() {
        // A keyboard is in use: only then does a button take the focus.
        compose.runOnUiThread { keyboard!!.requestInputMode(InputMode.Keyboard) }
        compose.waitForIdle()
        compose.onNodeWithTag("test_open").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithTag("test_open").assertIsFocused()
        // As Enter would: a touch would take the keyboard's focus away by itself.
        compose.onNodeWithTag("test_open").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("test_close").assertIsDisplayed()
    }

    private fun back() {
        compose.runOnUiThread {
            (ShadowDialog.getLatestDialog() as ComponentDialog)
                .onBackPressedDispatcher
                .onBackPressed()
        }
        compose.waitForIdle()
    }

    private fun assertClosed() {
        compose.onNodeWithTag("test_close").assertDoesNotExist()
        assertEquals(1, dismissed)
        compose.onNodeWithTag("test_open").assertIsFocused()
    }

    @Test
    fun `back closes a sheet and the focus goes back`() {
        sheet()
        openSheet()
        back()
        assertClosed()
    }

    @Test
    fun `a tap outside closes a sheet and the focus goes back`() {
        sheet()
        openSheet()
        // Material's scrim, named for a screen reader.
        compose.onNodeWithContentDescription("Close sheet").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertClosed()
    }

    @Test
    fun `a sheet's own action closes it and the focus goes back`() {
        sheet()
        openSheet()
        compose.onNodeWithTag("test_close").performClick()
        compose.waitForIdle()
        assertClosed()
    }

    @Test
    @Config(qualifiers = "w360dp-h320dp-xhdpi")
    fun `a sheet higher than the screen scrolls`() {
        compose.setContent {
            SabSortedTheme {
                ActionSheet(onDismiss = {}) {
                    Column { repeat(12) { TextOnlyButton("Row $it", {}, testTag = "test_row_$it") } }
                }
            }
        }
        compose.onNodeWithTag("test_row_11").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a sheet stays clear of a side cutout and of the keyboard`() {
        compose.setContent {
            SabSortedTheme {
                ActionSheet(
                    onDismiss = {},
                ) { TextOnlyButton("Wide", {}, wide = true, testTag = "test_wide") }
            }
        }
        compose.waitForIdle()
        compose.runOnUiThread {
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(90, 0, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 500))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(ShadowDialog.getLatestDialog().window!!.decorView, insets)
        }
        compose.waitForIdle()
        val button = compose.onNodeWithTag("test_wide").whole()
        assertTrue("starts at ${button.left}", button.left >= 90f)
        // The screen is 1280 high.
        assertTrue("ends at ${button.bottom}", button.bottom <= 1280f - 500f)
    }

    @Test
    fun `the gallery opens its real sheets, dialog and menu`() {
        compose.setContent { GalleryScreen() }
        listOf(
            Triple("sheets", "lab_gallery_open_more", "component_sheet"),
            Triple("sheets", "lab_gallery_open_sim", "component_sheet"),
            Triple("dialog", "lab_gallery_open_dialog", "component_dialog"),
        ).forEach { (section, button, opened) ->
            compose.onNodeWithTag("lab_gallery_list").performScrollToKey(section)
            compose.onNodeWithTag(button).performScrollTo().performClick()
            compose.onNodeWithTag(opened).assertExists()
            back()
            compose.onNodeWithTag(opened).assertDoesNotExist()
        }
        // The menu is a popup, not a dialog: a choice closes it.
        compose.onNodeWithTag("lab_gallery_list").performScrollToKey("menu")
        compose.onNodeWithTag("lab_gallery_open_menu").performScrollTo().performClick()
        compose.onNodeWithTag("lab_gallery_opened_menu_mute").performClick()
        compose.onNodeWithTag("component_menu").assertDoesNotExist()
    }

    @Test
    fun `the open place is selected and a tile is a button`() {
        var picked: Int? = null
        compose.setContent {
            SabSortedTheme {
                SheetPanel {
                    val tiles =
                        listOf(
                            SheetTile(R.drawable.ic_tag, "Offers", "test_offers"),
                            SheetTile(R.drawable.ic_ban, "Blocked", "test_blocked"),
                        )
                    SheetTiles(tiles, 0, { picked = it })
                }
            }
        }
        compose
            .onNodeWithTag("test_offers")
            .assertIsSelected()
            .assertRole(Role.Button)
            .assertTouchSize()
        compose
            .onNodeWithTag("test_blocked")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assertTouchSize()
            .performClick()
        assertEquals(1, picked)
    }

    @Test
    fun `a SIM is chosen only by a tap`() {
        var chosen: Int? = null
        val sims = listOf(SimOption(1, "Tara Mobile", "test_sim_1"), SimOption(2, "Gagan\nTelecom", "test_sim_2"))
        compose.setContent { SabSortedTheme { SheetPanel { SimChoice(sims, 1, { chosen = it }) } } }
        compose.onNodeWithText(words(R.string.component_sim_question)).assertIsDisplayed()
        compose.onNodeWithTag("test_sim_1").assertIsSelected().assertRole(Role.RadioButton)
        assertEquals(null, chosen)
        compose
            .onNodeWithTag("test_sim_2")
            .assertIsNotSelected()
            .assertTouchSize()
            .performClick()
        assertEquals(2, chosen)
        compose.onNodeWithText("Gagan Telecom", useUnmergedTree = true).assertExists()
    }

    private fun dialog() {
        open = true
        compose.setContent {
            SabSortedTheme {
                if (open) {
                    ConfirmDialog("Delete for good?", "Gone after this.", "Delete", { confirmed++ }, ::close)
                }
            }
        }
    }

    @Test
    fun `the keyboard starts on Cancel`() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        dialog()
        compose.onNodeWithTag("component_dialog_cancel").assertIsFocused().assertTouchSize()
        compose.onNodeWithTag("component_dialog_confirm").assertTouchSize()
        compose.onNodeWithText(words(R.string.component_cancel)).assertIsDisplayed()
    }

    @Test
    fun `back cancels a dialog`() {
        dialog()
        back()
        assertEquals(1, dismissed)
        assertEquals(0, confirmed)
    }

    @Test
    fun `a tap outside cancels and confirms nothing`() {
        dialog()
        compose.waitForIdle()
        compose.runOnUiThread {
            val window = ShadowDialog.getLatestDialog()
            val now = SystemClock.uptimeMillis()
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach {
                window.window!!.decorView.dispatchTouchEvent(MotionEvent.obtain(now, now, it, -10f, -10f, 0))
            }
        }
        compose.waitForIdle()
        assertEquals(1, dismissed)
        assertEquals(0, confirmed)
    }

    @Test
    fun `the dialog is dimmed as the design's scrim says`() {
        dialog()
        compose.waitForIdle()
        val window = ShadowDialog.getLatestDialog().window
        assertNotNull(window)
        assertEquals(0.4f, window!!.attributes.dimAmount, 0.01f)
    }

    @Test
    fun `a menu entry closes the menu and does its work, and back closes it`() {
        var muted = 0
        compose.setContent {
            SabSortedTheme {
                TextOnlyButton("Open", { open = true }, testTag = "test_open")
                ChatMenu(open, ::close, listOf(MenuEntry(R.drawable.ic_bell_off, "Mute", "test_mute") { muted++ }))
            }
        }
        compose.onNodeWithTag("test_open").performClick()
        compose.onNodeWithTag("test_mute").assertTouchSize().performClick()
        assertEquals(1, muted)
        assertEquals(1, dismissed)
        compose.onNodeWithTag("test_mute").assertDoesNotExist()
    }

    @Test
    fun `the sheet's handle says what it does and is big enough to tap`() {
        sheet()
        open = true
        compose.waitForIdle()
        compose.onNodeWithTag("component_sheet_handle", useUnmergedTree = true).assertExists()
        // What a screen reader lands on: Material's tappable wrapper, with the handle's name.
        val handle = compose.onNodeWithContentDescription(words(R.string.component_close_sheet))
        handle.assertHasClickAction()
        val size = handle.whole()
        val least = Size.touch.value * 2
        assertTrue("size $size", size.width >= least && size.height >= least)
        // Its lowest part too, where the scrolling content begins just under the drawn bar.
        handle.performTouchInput { click(bottomCenter - Offset(0f, 2f)) }
        compose.waitForIdle()
        assertEquals(1, dismissed)
    }

    // Tight lines let the marks of Hindi letters reach over the line, and a scrolling column cuts at its edge.
    @Test
    @Config(qualifiers = "hi-w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `the title of a real sheet has room above it inside the scroller`() {
        compose.setContent {
            SabSortedTheme {
                ActionSheet(onDismiss = {}) { SimChoice(listOf(SimOption(1, "Tara Mobile", "test_sim")), 1, {}) }
            }
        }
        compose.waitForIdle()
        val title = compose.onNodeWithText(words(R.string.component_sim_question))
        val scroller = compose.onNode(hasScrollAction()).fetchSemanticsNode()
        val room = title.whole().top - scroller.positionInRoot.y
        assertTrue("room $room", room >= Space.s2.value * 2)
        compose.onNodeWithTag("component_sheet").captureRoboImage("component-sheet-real-hindi-large.png")
    }

    @Test
    fun `the sheet's title is a heading`() {
        compose.setContent { SabSortedTheme { SheetPanel { SheetTitle("Which one?") } } }
        compose.onNodeWithText("Which one?").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun `a second tap on a menu entry while it closes does nothing`() {
        var muted = 0
        compose.setContent {
            SabSortedTheme {
                TextOnlyButton("Open", { open = true }, testTag = "test_open")
                ChatMenu(open, ::close, listOf(MenuEntry(R.drawable.ic_bell_off, "Mute", "test_mute") { muted++ }))
            }
        }
        repeat(2) { showing ->
            compose.mainClock.autoAdvance = true
            compose.onNodeWithTag("test_open").performClick()
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("test_mute").performClick()
            compose.mainClock.advanceTimeBy(48)
            compose.onNodeWithTag("test_mute").performClick()
            compose.mainClock.advanceTimeBy(48)
            // Once for each time it is shown.
            assertEquals(showing + 1, muted)
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
        }
    }

    @Test
    fun `confirm fires once for each time the dialog is shown, and back still closes one that stays open`() {
        compose.setContent {
            SabSortedTheme {
                // A caller that keeps it open while it works.
                if (open) {
                    ConfirmDialog("Delete?", "Gone.", "Delete", { confirmed++ }, { dismissed++ })
                }
            }
        }
        repeat(2) { showing ->
            open = true
            compose.onNodeWithTag("component_dialog_confirm").performClick()
            compose.onNodeWithTag("component_dialog_confirm").performClick()
            assertEquals(showing + 1, confirmed)
            assertEquals(showing, dismissed)
            back()
            assertEquals(showing + 1, dismissed)
            open = false
            compose.waitForIdle()
        }
    }

    @Test
    fun `a confirm right after a cancel does nothing`() {
        compose.setContent {
            SabSortedTheme { ConfirmDialog("Delete?", "Gone.", "Delete", { confirmed++ }, { dismissed++ }) }
        }
        compose.onNodeWithTag("component_dialog_cancel").performClick()
        compose.onNodeWithTag("component_dialog_confirm").performClick()
        assertEquals(1, dismissed)
        assertEquals(0, confirmed)
    }

    @Test
    @Config(qualifiers = "w360dp-h320dp-xhdpi", fontScale = 2f)
    fun `a real dialog with too many words scrolls them and keeps its buttons`() {
        compose.setContent {
            SabSortedTheme {
                ConfirmDialog("Delete for good?", "Gone after this. ".repeat(40), "Delete", {}, {})
            }
        }
        compose.onNode(hasScrollAction()).assertExists()
        listOf("component_dialog_cancel", "component_dialog_confirm").forEach {
            compose.onNodeWithTag(it).assertIsDisplayed().assertTouchSize()
        }
    }

    @Test
    fun `with motion off the dialog's window does not animate`() {
        Settings.Global.putFloat(
            RuntimeEnvironment.getApplication().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        dialog()
        compose.waitForIdle()
        assertEquals(
            0,
            ShadowDialog
                .getLatestDialog()
                .window!!
                .attributes.windowAnimations,
        )
    }

    @Test
    fun `a newer undo message takes the place of the older one, which was not undone`() {
        val host = SnackbarHostState()
        val results = mutableListOf<String>()
        compose.setContent {
            SabSortedTheme {
                val scope = rememberCoroutineScope()
                var count by remember { mutableIntStateOf(0) }
                TextOnlyButton(
                    "Move",
                    {
                        val message = "Moved ${++count}"
                        scope.launch { results += "$message ${host.showUndo(message, "Undo")}" }
                    },
                    testTag = "test_move",
                )
                UndoHost(host)
            }
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("test_move").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        // By its action: the message lies over the button.
        compose.onNodeWithTag("test_move").performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Moved 2").assertIsDisplayed()
        compose.onNodeWithText("Moved 1").assertDoesNotExist()
        assertEquals(listOf("Moved 1 false"), results)
    }

    private fun undoBounds(scale: Float): Pair<Rect, Rect> {
        val message = "12,345 संदेश रीसायकल बिन में गए"
        compose.setContent { Room(320.dp, scale) { UndoMessage(message, "वापस लाएँ", {}) } }
        return compose.onNodeWithText(message, useUnmergedTree = true).whole() to
            compose.onNodeWithTag("component_undo_button").whole()
    }

    @Test
    fun `with large text that does not fit beside it, the undo button has its own line at the end`() {
        val (words, button) = undoBounds(2f)
        assertTrue("$button under $words", button.top >= words.bottom)
        assertTrue("$button at the end", button.right > 320 * 2 * 0.9f)
    }

    @Test
    fun `at the normal text size the undo button stays beside the words`() {
        val (words, button) = undoBounds(1f)
        assertTrue("$button beside $words", button.left >= words.right && button.top < words.bottom)
    }

    private var undone: Boolean? = null

    private fun undo(timeout: Long? = null) {
        val host = SnackbarHostState()
        compose.setContent {
            val manager = LocalAccessibilityManager.current
            val slower =
                timeout?.let {
                    object : AccessibilityManager {
                        override fun calculateRecommendedTimeoutMillis(
                            originalTimeoutMillis: Long,
                            containsIcons: Boolean,
                            containsText: Boolean,
                            containsControls: Boolean,
                        ): Long = it
                    }
                }
            CompositionLocalProvider(LocalAccessibilityManager provides (slower ?: manager)) {
                SabSortedTheme {
                    val scope = rememberCoroutineScope()
                    TextOnlyButton(
                        "Move",
                        { scope.launch { undone = host.showUndo("Moved", "Undo") } },
                        testTag = "test_move",
                    )
                    UndoHost(host)
                }
            }
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("test_move").performClick()
        compose.mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun `the undo message stays long enough to be read, is announced and has a big button`() {
        undo()
        compose.onNodeWithTag("component_undo_button").assertTouchSize()
        compose.mainClock.advanceTimeBy(8_000)
        compose.onNodeWithText("Moved").assertIsDisplayed()
        val polite =
            SemanticsMatcher("polite") {
                it.config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Polite
            }
        compose.onNode(polite).assertExists()
        compose.mainClock.advanceTimeBy(3_000)
        compose.onNodeWithText("Moved").assertDoesNotExist()
        assertEquals(false, undone)
    }

    @Test
    fun `undo says yes to the caller`() {
        undo()
        compose.onNodeWithTag("component_undo_button").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(true, undone)
    }

    @Test
    fun `the phone's accessibility timeout keeps the message longer`() {
        undo(timeout = 30_000)
        compose.mainClock.advanceTimeBy(20_000)
        compose.onNodeWithText("Moved").assertIsDisplayed()
    }
}
