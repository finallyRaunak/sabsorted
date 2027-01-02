@file:Suppress("MatchingDeclarationName") // Named for what it holds, not for the enum alone.

package com.itoolverse.sabsorted.ui.theme

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext

enum class ThemeMode { SYSTEM, LIGHT, DARK }

private val LocalInsideTheme = staticCompositionLocalOf { false }

@Composable
fun SabSortedTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    colour: ThemeColour = ThemeColour.BLUE,
    black: Boolean = false,
    content: @Composable () -> Unit,
) {
    val batterySaver = batterySaverOn()
    val scale = animatorScale()
    val dark = isDark(mode, isSystemInDarkTheme(), batterySaver, Build.VERSION.SDK_INT)
    // Remembered: none of these has equals, so a new one recomposes everything under the theme.
    val scheme = remember(colour, dark, black) { colourScheme(colour, dark, black) }
    val tones = remember(scheme, dark) { tonesFor(scheme, dark) }
    val motion = remember(scale, batterySaver) { motionFor(scale, batterySaver) }
    val motionScheme = remember(motion) { TweenMotionScheme(motion) }
    // The window has one pair of bars. A theme inside another one, such as a preview, leaves them alone.
    if (!LocalInsideTheme.current) SystemBarIcons(dark)
    CompositionLocalProvider(
        LocalInsideTheme provides true,
        LocalTones provides tones,
        LocalMotion provides motion,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            motionScheme = motionScheme,
            shapes = SabSortedShapes,
            typography = SabSortedTypography,
            content = content,
        )
    }
}

// Android 8 and 9 have no dark switch for apps; battery saver stands in for it there.
internal fun isDark(
    mode: ThemeMode,
    systemNight: Boolean,
    batterySaver: Boolean,
    sdk: Int,
): Boolean =
    when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> systemNight || (sdk < Build.VERSION_CODES.Q && batterySaver)
    }

// The app's mode can differ from the phone's, which the bars' icons would otherwise follow.
@Composable
private fun SystemBarIcons(dark: Boolean) {
    val activity = LocalContext.current.activity() ?: return
    DisposableEffect(activity, dark) {
        val clear = Color.Transparent.toArgb()
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(clear, clear) { dark },
            navigationBarStyle = SystemBarStyle.auto(LightNavScrim.toArgb(), DarkNavScrim.toArgb()) { dark },
        )
        onDispose {}
    }
}

private tailrec fun Context.activity(): ComponentActivity? =
    when (this) {
        is ComponentActivity -> this
        is ContextWrapper -> baseContext.activity()
        else -> null
    }
