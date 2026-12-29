// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesFileSerializer
import androidx.datastore.preferences.core.intPreferencesKey
import java.io.InputStream
import java.io.OutputStream

private val FORMAT = intPreferencesKey("format")
private const val FORMAT_VERSION = 1

/**
 * The library's preferences format, with a mark of a whole file: a key written after all the others. An empty
 * file, or one that lost entries at its end, still parses, and would pass for a person who chose nothing.
 * Without the mark it is damage. A file that does not exist is not read at all.
 */
internal object MarkedPreferences : Serializer<Preferences> by PreferencesFileSerializer {
    override suspend fun readFrom(input: InputStream): Preferences {
        val preferences = PreferencesFileSerializer.readFrom(input)
        if (FORMAT !in preferences) throw CorruptionException("not a whole preferences file")
        return preferences
    }

    override suspend fun writeTo(
        t: Preferences,
        output: OutputStream,
    ) {
        val marked = t.toMutablePreferences()
        // Taken out and put back, so that it is last.
        marked.remove(FORMAT)
        marked[FORMAT] = FORMAT_VERSION
        PreferencesFileSerializer.writeTo(marked, output)
    }
}
