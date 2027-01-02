package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.ui.components.SenderCode
import com.itoolverse.sabsorted.ui.components.SortingCard
import com.itoolverse.sabsorted.ui.components.SortingCount
import com.itoolverse.sabsorted.ui.components.SortingState
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The sender code and the sorting progress. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class BannerSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val live = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)
    private val unknownAmount =
        SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)

    @Test
    fun `a government sender is explained as any other`() {
        compose.setContent { SabSortedTheme { SenderCode("AX", "NILAGV", MessageType.GOVERNMENT) } }
        listOf("AX", "NILAGV", "G", words(R.string.component_sender_government)).forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
    }

    @Test
    fun `a sender with no ending has two parts`() {
        compose.setContent { SabSortedTheme { SenderCode("VM", "NILABK", MessageType.NONE) } }
        compose.onNodeWithText(words(R.string.component_sender_name)).assertIsDisplayed()
        compose.onNodeWithText(words(R.string.component_sender_service)).assertDoesNotExist()
    }

    private var done by mutableIntStateOf(1240)

    private fun progress() =
        compose.setContent {
            val state = if (done == 3180) SortingState.DONE else SortingState.RUNNING
            SabSortedTheme { SortingCount(done, 3180, state) }
        }

    @Test
    fun `sorting is announced when it ends and not at each step`() {
        progress()
        compose.onNodeWithText("1,240", substring = true).assert(SemanticsMatcher("quiet") { !live.matches(it) })
        done = 2000
        compose.onNodeWithText("2,000", substring = true).assert(SemanticsMatcher("quiet") { !live.matches(it) })
        done = 3180
        compose.onNodeWithText("3,180", substring = true).assert(live)
    }

    @Test
    fun `an unknown total shows a bar of no amount and no nought`() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            SabSortedTheme {
                SortingCard(0, null, SortingState.RUNNING)
                SortingCount(0, null, SortingState.RUNNING)
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onAllNodesWithText("0", substring = true).assertCountEquals(0)
        compose
            .onAllNodes(unknownAmount, useUnmergedTree = true)
            .assertCountEquals(2)
    }

    @Test
    fun `paused with an unknown total keeps still`() {
        compose.setContent { SabSortedTheme { SortingCard(40, null, SortingState.PAUSED) } }
        compose.onNodeWithTag("component_sorting_bar", useUnmergedTree = true).assert(unknownAmount)
        compose.onNodeWithText(words(R.string.component_sorting_paused), substring = true).assertExists()
    }
}
