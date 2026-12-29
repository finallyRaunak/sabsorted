// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.storage

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream

class ByteSearchTest {
    private fun count(
        text: String,
        block: Int,
        stream: (ByteArray) -> InputStream = ::ByteArrayInputStream,
    ) = countBytes(stream(text.toByteArray()), "word".toByteArray(), block)

    @Test
    fun `a word is found wherever the blocks are cut`() {
        val text = "word..word....wordword.word"

        (1..text.length + 1).forEach { assertEquals("blocks of $it", 5, count(text, it)) }
    }

    @Test
    fun `a word is found when the stream hands out less than a block`() {
        val trickle = { bytes: ByteArray ->
            object : FilterInputStream(ByteArrayInputStream(bytes)) {
                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ) = super.read(b, off, minOf(len, 3))
            }
        }

        assertEquals(2, count("..word......word", 64, trickle))
    }

    @Test
    fun `nothing is found in a part of the word, or in nothing`() {
        assertEquals(0, count("wor wrd ord", 2))
        assertEquals(0, count("", 8))
    }
}
