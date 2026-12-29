// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.app.Instrumentation
import android.os.Bundle
import androidx.sqlite.SQLiteConnection
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import java.io.File

/** A new folder for one test, gone when the test ends. */
class ScratchFolder : ExternalResource() {
    lateinit var root: File
        private set

    override fun before() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        root = File(context.cacheDir, "lab-device-test")
        root.deleteRecursively()
        assertTrue(root.mkdirs())
    }

    override fun after() {
        root.deleteRecursively()
    }
}

/**
 * A line of the instrumentation output, seen with `am instrument`. Numbers and fixed words only.
 * Nothing is written to the device.
 */
internal fun note(line: String) {
    // 2 is "still running"; the codes 0 and below would end the test in the runner's eyes.
    InstrumentationRegistry.getInstrumentation().sendStatus(
        2,
        Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\nLAB $line") },
    )
}

internal fun SQLiteConnection.texts(sql: String): List<String> =
    prepare(sql).use { statement ->
        buildList { while (statement.step()) add(statement.getText(0)) }
    }
