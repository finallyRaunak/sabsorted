package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.ui.components.ChatMenuPanel
import com.itoolverse.sabsorted.ui.components.ConfirmContent
import com.itoolverse.sabsorted.ui.components.DENSITY
import com.itoolverse.sabsorted.ui.components.MenuEntry
import com.itoolverse.sabsorted.ui.components.Room
import com.itoolverse.sabsorted.ui.components.SenderCode
import com.itoolverse.sabsorted.ui.components.SheetPanel
import com.itoolverse.sabsorted.ui.components.SheetTiles
import com.itoolverse.sabsorted.ui.components.SimChoice
import com.itoolverse.sabsorted.ui.components.UndoMessage
import com.itoolverse.sabsorted.ui.components.cuts
import com.itoolverse.sabsorted.ui.components.textLayout
import com.itoolverse.sabsorted.ui.components.whole
import com.itoolverse.sabsorted.ui.theme.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The narrowest screen in Hindi with text at a scale of 2. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "hi-w320dp-h2000dp-xhdpi")
class NarrowSheetScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) =
        compose.setContent {
            Room(320.dp, 2f) { Column(Modifier.verticalScroll(rememberScrollState())) { content() } }
        }

    private fun screen(): Rect = compose.onRoot().whole()

    private fun assertWhole(vararg texts: String) =
        texts.forEach {
            assertEquals(it, emptyList<String>(), compose.onNodeWithText(it, useUnmergedTree = true).cuts(screen()))
        }

    // A button's centred words are laid out in all the room there was, so their boxes say nothing of where they
    // are drawn: ask whether they fit the button on one line.
    private fun assertLabel(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true)
        val layout = node.textLayout()
        assertEquals(text, 1, layout.lineCount)
        assertFalse(text, layout.isLineEllipsized(0))
        assertTrue(text, layout.multiParagraph.maxIntrinsicWidth <= node.whole().width + 1)
        assertTrue(text, node.whole().left >= screen().left && node.whole().right <= screen().right)
    }

    private fun assertControl(tag: String) {
        val bounds = compose.onNodeWithTag(tag).whole()
        val least = Size.touch.value * DENSITY
        assertTrue("$tag is small: $bounds", bounds.width >= least && bounds.height >= least)
        assertTrue("$tag is pushed out: $bounds", bounds.left >= screen().left && bounds.right <= screen().right)
    }

    @Test
    fun `tile labels are whole`() {
        show { SheetPanel { SheetTiles(moreTiles(), 0, {}) } }
        listOf(
            R.string.lab_gallery_sheet_offers,
            R.string.lab_gallery_sheet_starred,
            R.string.lab_gallery_sheet_blocked,
            R.string.lab_gallery_sheet_bin,
            R.string.lab_gallery_sheet_settings,
        ).forEach { assertWhole(words(it)) }
        assertControl("lab_gallery_more_bin")
    }

    @Test
    fun `the SIM choice is whole`() {
        show { SheetPanel { SimChoice(madeUpSims, 1, {}) } }
        assertWhole(words(R.string.component_sim_question), "Gagan Telecom")
        assertControl("lab_gallery_sim_2")
    }

    @Test
    fun `the dialog's buttons and count are whole`() {
        val text = "ये 12,345 संदेश वापस नहीं आएँगे।"
        val delete = words(R.string.lab_gallery_sheet_delete)
        show { ConfirmContent(words(R.string.lab_gallery_sheet_delete_title), text, delete, {}, {}) }
        assertWhole(text)
        assertLabel(delete)
        assertLabel(words(R.string.component_cancel))
        assertControl("component_dialog_cancel")
        assertControl("component_dialog_confirm")
    }

    @Test
    fun `menu labels are whole`() {
        val label = words(R.string.lab_gallery_sheet_archive)
        show { ChatMenuPanel(listOf(MenuEntry(R.drawable.ic_archive, label, "test_archive") {})) }
        assertWhole(label)
        assertControl("test_archive")
    }

    @Test
    fun `the undo message's words and button are whole`() {
        val message = "12,345 संदेश रीसायकल बिन में गए"
        show { UndoMessage(message, words(R.string.component_undo_move), {}) }
        assertWhole(message, words(R.string.component_undo_move))
        assertControl("component_undo_button")
    }

    @Test
    fun `banner words and buttons are whole`() {
        show { BannerSamples() }
        assertWhole(
            words(R.string.lab_gallery_sheet_careful_title),
            words(R.string.lab_gallery_sheet_block_sender),
            words(R.string.lab_gallery_sheet_see_why),
        )
        assertControl("lab_gallery_banner_block")
        assertControl("lab_gallery_banner_why")
    }

    @Test
    fun `a sender code is never broken`() {
        show { SenderCode("VM", "NILABK", MessageType.TRANSACTIONAL) }
        assertWhole("NILABK", words(R.string.component_sender_transactional), words(R.string.component_sender_name))
    }

    @Test
    fun `counts are whole`() {
        show { ProgressSamples() }
        assertWhole("3,180", "986")
        assertWhole(words(R.string.component_sorting_count, "1,240", "3,180"))
    }
}
