// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The answers of the data commands: small files of numbers and ids in the Lab's folder, which the script reads.

package com.itoolverse.sabsorted.lab.data

import android.content.Context
import com.itoolverse.sabsorted.lab.labDirectory
import java.io.File

internal fun dataDirectory(context: Context) = File(labDirectory(context), "data").apply { mkdirs() }

/** JSON of numbers, fixed words and ids. Never give it anything of a message. */
internal fun json(value: Any?): String =
    when (value) {
        null -> "null"
        is Number -> value.toString()
        is Boolean -> if (value) "1" else "0"
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { json(it.key.toString()) + ":" + json(it.value) }
        is Iterable<*> -> value.joinToString(",", "[", "]") { json(it) }
        else -> "\"" + value.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

/** Written whole or not at all: the script takes a file that is there as the answer. */
internal fun writeAtOnce(
    file: File,
    text: String,
) {
    val part = File(file.path + ".part")
    part.writeText(text)
    check(part.renameTo(file))
}
