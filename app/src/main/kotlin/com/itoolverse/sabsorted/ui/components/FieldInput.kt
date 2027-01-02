package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler

// A pasted or typed line break cannot be seen in a field of one line. CR with LF is one break.
private val LINE_BREAK = Regex("\r\n|[\n\r\u000B\u000C\u0085\u2028\u2029]")

/** Puts [with] where typed or pasted text has a line break, and changes nothing else. */
internal fun replacingLineBreaks(with: String) =
    InputTransformation {
        // From the end, so that the earlier places stay where they are.
        LINE_BREAK
            .findAll(asCharSequence().toString())
            .toList()
            .asReversed()
            .forEach { replace(it.range.first, it.range.last + 1, with) }
    }

// A handler takes the place of what the keyboard's action does by itself, so that is asked for too.
internal fun thenDefault(onAction: () -> Unit) =
    KeyboardActionHandler { performDefaultAction ->
        onAction()
        performDefaultAction()
    }
