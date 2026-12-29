// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.storage

import java.io.InputStream

private const val BLOCK = 1 shl 16

/**
 * How often [sought] is in the bytes of [input]. It reads a block at a time, so that a file of tens
 * of megabytes can be searched within the memory of a small phone.
 */
internal fun countBytes(
    input: InputStream,
    sought: ByteArray,
    block: Int = BLOCK,
): Int {
    val buffer = ByteArray(block + sought.size - 1)
    var kept = 0
    var found = 0
    while (true) {
        val read = input.read(buffer, kept, block)
        if (read < 0) return found
        val end = kept + read
        for (start in 0..end - sought.size) {
            if (sought.indices.all { buffer[start + it] == sought[it] }) found++
        }
        // The last bytes are looked at again with the next block: a word may cross over.
        kept = minOf(end, sought.size - 1)
        buffer.copyInto(buffer, 0, end - kept, end)
    }
}
