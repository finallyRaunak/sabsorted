package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.ui.brand.BrandLogo
import com.itoolverse.sabsorted.ui.theme.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class AvatarScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var drawn = 0

    @Composable
    private fun Probe(look: AvatarLook) {
        SideEffect { drawn++ }
        Text(look::class.java.simpleName)
    }

    @Test
    fun `an equal look is not drawn again`() {
        var tick by mutableIntStateOf(0)
        compose.setContent {
            Text("$tick")
            Probe(AvatarLook.Person("Asha"))
            Probe(AvatarLook.Business("Nila Bank"))
        }
        compose.waitForIdle()
        tick++
        compose.waitForIdle()
        assertEquals(2, drawn)
    }

    @Test
    fun `looks differ by name and logo, and do not print the name`() {
        assertEquals(AvatarLook.Person("Asha").hashCode(), AvatarLook.Person("Asha").hashCode())
        assertNotEquals(AvatarLook.Person("Asha"), AvatarLook.Person("Usha"))
        assertNotEquals(AvatarLook.Person("Asha"), AvatarLook.Business("Asha"))
        assertNotEquals(AvatarLook.Business("Asha"), AvatarLook.Business("Asha", BrandLogo(1)))
        assertEquals(AvatarLook.Business("Asha", BrandLogo(1)), AvatarLook.Business("Asha", BrandLogo(1)))
        listOf(AvatarLook.Person("Asha"), AvatarLook.Business("Asha")).forEach {
            assertEquals(false, "Asha" in it.toString())
        }
    }

    @Test
    fun `the initial stays well inside the circle with the largest text`() {
        var name by mutableStateOf("W")
        var ink = Color.Unspecified
        var fill = Color.Unspecified
        compose.setContent {
            Room(360.dp, 2f) {
                ink = MaterialTheme.colorScheme.onPrimaryContainer
                fill = MaterialTheme.colorScheme.primaryContainer
                Box(Modifier.size(80.dp).background(Color.White).testTag("page"), Alignment.Center) {
                    Avatar(AvatarLook.Person(name))
                }
            }
        }
        val faults =
            listOf("श्री", "क्षि", "ع", "W").mapNotNull {
                name = it
                compose.waitForIdle()
                val pixels = compose.onNodeWithTag("page").captureToImage().toPixelMap()
                val centre = pixels.width / 2f
                var far = 0f
                for (x in 0 until pixels.width) {
                    for (y in 0 until pixels.height) {
                        // Nearer to the ink than to what is behind it.
                        val colour = pixels[x, y]
                        val toInk = apart(colour, ink)
                        if (toInk < apart(colour, fill) && toInk < apart(colour, Color.White)) {
                            far = maxOf(far, hypot(x + 0.5f - centre, y + 0.5f - centre))
                        }
                    }
                }
                // Two dp of the circle stay clear around the letter.
                val room = (Size.avatar.value / 2 - 2) * DENSITY
                "$it reaches $far of $room".takeIf { far == 0f || far > room }
            }
        assertEquals(emptyList<String>(), faults)
    }

    private fun apart(
        one: Color,
        other: Color,
    ) = abs(one.red - other.red) + abs(one.green - other.green) + abs(one.blue - other.blue)
}
