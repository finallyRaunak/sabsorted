package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import com.itoolverse.sabsorted.R

/**
 * Holding anywhere in this, also on a link or a button in it, calls [onLongClick] and nothing else. A tap and a
 * drag go where they would without it. A screen reader gets it as the long press action.
 *
 * Not combinedClickable: a link or a button inside takes the touch first, and a hold would then open the link.
 * So this looks at each touch before they do, and once it is a hold, takes the rest of it from them.
 */
@Composable
internal fun Modifier.holdable(onLongClick: (() -> Unit)?): Modifier {
    if (onLongClick == null) return this
    val hold by rememberUpdatedState(onLongClick)
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.component_message_options)
    return semantics {
        onLongClick(label) {
            hold()
            true
        }
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // Already taken: the touch that stops a moving list is no hold.
            if (down.isConsumed || !isHeld(down)) return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            hold()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

// True when the finger stays down and in place for as long as a long press takes.
private suspend fun AwaitPointerEventScope.isHeld(down: PointerInputChange): Boolean =
    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        var still = true
        while (still) {
            val finger = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id }
            still = finger != null &&
                finger.pressed &&
                (finger.position - down.position).getDistance() <= viewConfiguration.touchSlop
            // A list that started to scroll has taken the move by the last pass.
            val after = awaitPointerEvent(PointerEventPass.Final).changes.find { it.id == down.id }
            if (after != null && after.positionChanged() && after.isConsumed) still = false
        }
        false
    } ?: true
