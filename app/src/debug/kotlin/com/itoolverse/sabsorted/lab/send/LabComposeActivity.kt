// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.itoolverse.sabsorted.lab.isLabEmulator
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme

/** The number of an `sms:` or `smsto:` address, without what a person may write between digits. */
internal fun addressedNumber(schemeSpecificPart: String?): String =
    schemeSpecificPart.orEmpty().substringBefore('?').filterNot { it == ' ' || it == '-' }

/** Where other apps ask the SMS app to write a message. Nothing is sent without a tap on Send. */
class LabComposeActivity : ComponentActivity() {
    private var number = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        number = addressedNumber(intent.data?.schemeSpecificPart)
        LabSend.recoverOnce(this)
        if (savedInstanceState == null) fill(intent)
        setContent {
            SabSortedTheme {
                Compose(number)
            }
        }
    }

    override fun onStop() {
        // Turning the screen or changing the theme is not leaving. The drafts are saved before this returns.
        if (!isChangingConfigurations) LabSend.leftAll()
        super.onStop()
    }

    /** Text from another app goes after a draft that is already there. */
    private fun fill(intent: Intent) {
        val text = intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        LabSend.store(this).edit {
            drafts[number] = drafts[number]?.let { "$it\n$text" } ?: text
        }
    }
}

@Composable
private fun LabComposeActivity.Compose(number: String) {
    val store = remember { LabSend.store(this) }
    val revision by SendStore.changes.collectAsState()
    val data = remember(revision) { store.read() }
    val last = data.sends.lastOrNull { it.number == number }
    val text = data.drafts[number].orEmpty()
    LabComposeScreen(
        ComposeState(
            isEmulator = isLabEmulator(),
            number = number,
            text = text,
            state = last?.state,
            canUndo = last?.state == SendState.UNDO_WAIT && last.owner == LabSend.process,
            undoSeconds = data.undoSeconds,
        ),
        // The box is the draft: every change is saved, so there is nothing left to save on leaving.
        onText = { typed ->
            store.edit { if (typed.isEmpty()) drafts.remove(number) else drafts[number] = typed }
        },
        onSend = { LabSend.hold(this, number).start(data.undoSeconds) },
        onUndo = { LabSend.hold(this, number).undo() },
    )
}
