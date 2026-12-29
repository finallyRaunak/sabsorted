// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What quick_check answers, and which answers move user.db: only those that prove damage (DATA-39).

package com.itoolverse.sabsorted.data.db

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val CHECK = "PRAGMA quick_check"
private const val PREFIX = "*** in database main ***\nTree 3 page 3: "

private fun unread(code: Int) = PREFIX + "unable to get the page. error code=$code"

/** Answers that say nothing certain about the file, whether given once or every time. */
private val NOT_PROOF: Map<String, List<String>> =
    mapOf(
        "a read error" to listOf(unread(10)),
        "a read error with an extended code" to listOf(unread(522)),
        "an I/O code that mentions corruption" to listOf(unread(8458)),
        "no memory" to listOf(unread(7)),
        "busy" to listOf(unread(5)),
        "full storage" to listOf(unread(13)),
        "a read error and the pages it hid" to listOf(unread(10) + "\nPage 4: never used\nPage 5: never used"),
        "a read error beside corruption" to
            listOf(
                unread(11) + "\n" + PREFIX + "unable to get the page. error code=10",
            ),
        "a read error in a later row" to listOf("row 1 missing from index made_up", unread(10)),
        "no rows" to emptyList(),
        "a blank row" to listOf(""),
        "a page that could not be fetched" to listOf(PREFIX + "failed to get page 7"),
        "a page that could not be fetched and what it hid" to
            listOf(PREFIX + "failed to get page 7\nPage 8: never used\nPage 9: never used"),
        "a page that could not be fetched beside corruption" to
            listOf(unread(11) + "\nTree 4 page 4: failed to get page 7"),
    )

private val PROOF: Map<String, List<String>> =
    mapOf(
        "a corrupt page" to listOf(unread(11)),
        "a corrupt page, extended code" to listOf(unread(267)),
        "not a database" to listOf(unread(26)),
        "a page that cannot be set up" to listOf(PREFIX + "btreeInitPage() returns error code 11"),
    )

/** Text without a code. */
private val PLAIN = listOf(PREFIX + "Failed to read ptrmap key=7", "row 1 missing from index made_up")

class QuickCheckTest {
    @get:Rule val app = KeeperFixture()

    private var asked = 0

    private fun faking(answer: (Int) -> List<String>?) =
        app.start(driver = HookedDriver(answer = { if (it == CHECK) answer(++asked) else null }))

    private fun freshFile(): ByteArray {
        app.clear()
        asked = 0
        app.fill()
        return app.userFile.readBytes()
    }

    private fun DatabaseKeeper.generation() = runBlocking { user { it.dao().info()?.generationId } }

    private fun assertUntouched(
        name: String,
        bytes: ByteArray,
    ) {
        assertArrayEquals(name, bytes, app.userFile.readBytes())
        assertEquals(name, emptyList<Any>(), app.setAside())
        assertNull(name, app.phone.state.value.userDataSetAsideAt)
    }

    @Test
    fun anAnswerThatProvesNothingLeavesTheFileAndTheNextUseAsksAgain() {
        for ((name, rows) in NOT_PROOF) {
            val bytes = freshFile()
            val keeper = faking { if (it == 1) rows else null }

            assertNull(name, keeper.generation())
            assertUntouched(name, bytes)
            assertNotNull(name, keeper.generation())
            assertEquals(name, 2, asked)
            assertUntouched(name, bytes)
        }
    }

    @Test
    fun anAnswerThatKeepsProvingNothingNeverMovesTheFile() {
        for ((name, rows) in NOT_PROOF) {
            val bytes = freshFile()
            val keeper = faking { rows }

            repeat(3) { assertNull(name, keeper.generation()) }

            assertUntouched(name, bytes)
            assertNotNull(name, app.start().generation())
        }
    }

    @Test
    fun aDamageCodeInARowSetsTheFileAside() {
        for ((name, rows) in PROOF) {
            freshFile()

            assertNotNull(name, faking { rows }.generation())

            assertEquals(name, 1, app.setAside().size)
        }
    }

    @Test
    fun textWithoutACodeIsBelievedOnlyWhenASecondCheckSaysTheSame() {
        for (text in PLAIN) {
            val bytes = freshFile()
            val once = faking { if (it == 1) listOf(text) else null }

            assertNotNull(text, once.generation())
            assertUntouched(text, bytes)
            assertEquals(text, 2, asked)

            freshFile()
            assertNotNull(text, faking { listOf(text) }.generation())
            assertEquals(text, 1, app.setAside().size)
        }
    }

    @Test
    fun aSecondCheckThatSaysSomethingElseProvesNothing() {
        val bytes = freshFile()

        assertNull(faking { listOf("row $it missing from index made_up") }.generation())

        assertUntouched("changing text", bytes)
    }
}
