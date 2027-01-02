package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones
import kotlinx.coroutines.launch

private val sheetShape: CornerBasedShape
    @Composable get() = MaterialTheme.shapes.extraLarge.copy(bottomStart = ZeroCornerSize, bottomEnd = ZeroCornerSize)

// How a choice in a sheet is made. In the real sheet, once for each time it is shown.
private val LocalChoice = staticCompositionLocalOf<(choice: () -> Unit) -> Unit> { { choice -> choice() } }

/**
 * A sheet from the bottom. Back, a tap outside, its handle and [content]'s `close` all end in [onDismiss], after
 * which the caller stops showing it. It opens whole and scrolls where the screen is too low for it.
 *
 * Taps can still land while it slides away. `close` counts once for each time the sheet is shown, and so does a
 * pick in [SheetTiles] or [SimChoice]. Any other button in [content] can be tapped twice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "component_sheet",
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val closing = remember { booleanArrayOf(false) }
    val chosen = remember { booleanArrayOf(false) }
    val close: () -> Unit = {
        if (!closing[0]) {
            closing[0] = true
            // A touch can stop the hiding: the sheet is done with all the same.
            scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
        }
    }
    val choose: (() -> Unit) -> Unit = { choice ->
        if (!chosen[0]) {
            chosen[0] = true
            choice()
        }
    }
    ModalBottomSheet(
        // While closing, the end of the hiding calls it.
        onDismissRequest = { if (!closing[0]) onDismiss() },
        modifier = modifier.testTag(testTag),
        sheetState = state,
        shape = sheetShape,
        containerColor = MaterialTheme.tones.sheet,
        scrimColor = MaterialTheme.colorScheme.scrim,
        dragHandle = {
            // Material's wrapper makes it the thing to tap, and takes this name as its own.
            val label = stringResource(R.string.component_close_sheet)
            SheetHandle(Modifier.testTag("component_sheet_handle").semantics { contentDescription = label })
        },
        // With the sides, for a camera cutout or a navigation bar there, and with the keyboard.
        contentWindowInsets = { WindowInsets.safeDrawing },
    ) {
        // Only the real sheet scrolls: one drawn in place may stand in a page that does.
        SheetBody(Modifier.verticalScroll(rememberScrollState())) {
            CompositionLocalProvider(LocalChoice provides choose) { content(close) }
        }
    }
}

/** The same sheet without a window, to be drawn in place. */
@Composable
fun SheetPanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = Surface(modifier = modifier.fillMaxWidth(), shape = sheetShape, color = MaterialTheme.tones.sheet) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        SheetHandle()
        SheetBody(content = content)
    }
}

// A whole touch target high: what scrolls under it takes the taps that Compose would add around a smaller one.
@Composable
private fun SheetHandle(modifier: Modifier = Modifier) =
    Box(modifier.size(Size.fab, Size.touch), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(Space.s8, Space.s1)
                .background(MaterialTheme.colorScheme.outline, CircleShape),
        )
    }

@Composable
private fun SheetBody(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier =
        modifier
            .fillMaxWidth()
            .padding(start = Space.s3, top = Space.s2, end = Space.s3, bottom = Space.s6),
    content = content,
)

/** The question or name at the top of a sheet. */
@Composable
fun SheetTitle(
    text: String,
    modifier: Modifier = Modifier,
) = Text(
    text = text,
    modifier =
        modifier
            .fillMaxWidth()
            .padding(start = Space.s3, end = Space.s3, bottom = Space.s2)
            .semantics { heading() },
    color = MaterialTheme.colorScheme.onSurface,
    style = MaterialTheme.typography.titleLarge,
)

/** A place that a sheet leads to. Remember the list of them: a new list is drawn again. */
class SheetTile(
    @DrawableRes val icon: Int,
    val label: String,
    val testTag: String,
) {
    // By hand, not a data class: the text must not turn up in toString().
    override fun equals(other: Any?) =
        this === other ||
            (other is SheetTile && icon == other.icon && label == other.label && testTag == other.testTag)

    override fun hashCode() = listOf(icon, label, testTag).hashCode()
}

private const val MOST_COLUMNS = 3

/** Places in three columns, or fewer with large text. [current] is the one that is open, if any. */
@Composable
fun SheetTiles(
    tiles: List<SheetTile>,
    current: Int?,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) = EvenColumns(
    choices = (MOST_COLUMNS downTo 1).toList(),
    gap = Space.s1,
    modifier = modifier.fillMaxWidth(),
) {
    val colours = MaterialTheme.colorScheme
    val choose = LocalChoice.current
    tiles.forEachIndexed { index, tile ->
        val open = index == current
        val ink = if (open) colours.onSecondaryContainer else colours.onSurface
        Column(
            modifier =
                Modifier
                    .testTag(tile.testTag)
                    .clip(MaterialTheme.shapes.large)
                    .background(if (open) colours.secondaryContainer else MaterialTheme.tones.sheet)
                    .clickable(role = Role.Button) { choose { onPick(index) } }
                    // Only the open one says so: "not selected" would be read on every other tile.
                    .semantics { if (open) selected = true }
                    .heightIn(min = Size.touch + Space.s8)
                    .padding(horizontal = Space.s1, vertical = Space.s2),
            verticalArrangement = Arrangement.spacedBy(Space.s1, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(painterResource(tile.icon), contentDescription = null, Modifier.size(Size.icon), ink)
            Text(
                text = tile.label,
                color = ink,
                style = MaterialTheme.typography.bodyMedium,
                // Heavier as well as coloured, so that colour is not the only sign.
                fontWeight = if (open) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * A SIM in the phone: its slot, counted from 1, and the network's name for it.
 * Remember the list of them: a new list is drawn again.
 */
class SimOption(
    val slot: Int,
    val carrier: String,
    val testTag: String,
) {
    override fun equals(other: Any?) =
        this === other ||
            (other is SimOption && slot == other.slot && carrier == other.carrier && testTag == other.testTag)

    override fun hashCode() = listOf(slot, carrier, testTag).hashCode()
}

/** Which SIM to send from. [chosen] is the slot in use; nothing changes until one is tapped. */
@Composable
fun ColumnScope.SimChoice(
    sims: List<SimOption>,
    chosen: Int?,
    onChoose: (Int) -> Unit,
) {
    SheetTitle(stringResource(R.string.component_sim_question))
    val choose = LocalChoice.current
    Column(Modifier.selectableGroup()) {
        sims.forEach { sim ->
            RadioRow(
                title = stringResource(R.string.component_sim_slot, sim.slot),
                selected = sim.slot == chosen,
                onSelect = { choose { onChoose(sim.slot) } },
                icon = R.drawable.ic_card_sim,
                note = oneLine(sim.carrier).ifEmpty { null },
                testTag = sim.testTag,
            )
        }
    }
}
