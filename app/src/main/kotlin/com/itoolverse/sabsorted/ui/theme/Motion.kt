package com.itoolverse.sabsorted.ui.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

private const val QUICK_MILLIS = 180
private const val STANDARD_MILLIS = 240
private const val EASE_START = 0.2f

/** How long the app's own movements take. Both are zero when nothing should move. */
@Immutable
class Motion(
    val quickMillis: Int,
    val standardMillis: Int,
)

val Ease = CubicBezierEasing(EASE_START, 0f, 0f, 1f)

// Compose stretches every duration by the animator scale itself, so only "off" is a case here.
internal fun motionFor(
    animatorScale: Float,
    batterySaver: Boolean,
): Motion =
    if (animatorScale == 0f || batterySaver) {
        Motion(0, 0)
    } else {
        Motion(QUICK_MILLIS, STANDARD_MILLIS)
    }

val LocalMotion = staticCompositionLocalOf { Motion(QUICK_MILLIS, STANDARD_MILLIS) }

val MaterialTheme.motion: Motion
    @Composable @ReadOnlyComposable
    get() = LocalMotion.current

// Material's components take their movements from here.
internal class TweenMotionScheme(
    private val motion: Motion,
) : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = tween(motion.standardMillis, easing = Ease)

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = tween(motion.quickMillis, easing = Ease)

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = tween(motion.standardMillis, easing = Ease)

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = tween(motion.standardMillis, easing = Ease)

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = tween(motion.quickMillis, easing = Ease)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = tween(motion.standardMillis, easing = Ease)
}

/** Battery saver, followed while the screen is open. */
@Composable
internal fun batterySaverOn(): Boolean {
    val context = LocalContext.current
    val power = context.getSystemService(PowerManager::class.java)
    // Asking is a call into the system, so not on every recomposition.
    val first = remember(context) { power.isPowerSaveMode }
    val on by produceState(first, context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    value = power.isPowerSaveMode
                }
            }
        context.registerReceiver(receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        // It may have changed before the receiver was there.
        value = power.isPowerSaveMode
        awaitDispose { context.unregisterReceiver(receiver) }
    }
    return on
}

/** The phone's animator scale, followed while the screen is open. */
@Composable
internal fun animatorScale(): Float {
    val resolver = LocalContext.current.contentResolver

    fun read() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    val first = remember(resolver) { read() }
    val scale by produceState(first, resolver) {
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    value = read()
                }
            }
        val setting = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        resolver.registerContentObserver(setting, false, observer)
        value = read()
        awaitDispose { resolver.unregisterContentObserver(observer) }
    }
    return scale
}
