// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

/** Reads an exported schema file. Objects become maps, arrays lists and numbers text. */
internal class Json(
    private val text: String,
) {
    private var at = 0

    fun value(): Any? {
        skipSpace()
        return when (text[at]) {
            '{' -> items('}') { string() to after(':') }.toMap()
            '[' -> items(']') { value() }
            '"' -> string()
            else -> bare()
        }
    }

    private fun after(separator: Char): Any? {
        skipSpace()
        check(text[at++] == separator) { "not the expected JSON" }
        return value()
    }

    private fun <T> items(
        end: Char,
        item: () -> T,
    ): List<T> {
        val found = mutableListOf<T>()
        at++
        skipSpace()
        while (text[at] != end) {
            skipSpace()
            found += item()
            skipSpace()
            if (text[at] == ',') at++
        }
        at++
        return found
    }

    private fun string(): String {
        check(text[at++] == '"') { "not the expected JSON" }
        val out = StringBuilder()
        while (text[at] != '"') {
            if (text[at] != '\\') {
                out.append(text[at++])
                continue
            }
            val escaped = text[at + 1]
            at += 2
            when (escaped) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'u' -> out.append(unicode())
                else -> out.append(escaped)
            }
        }
        at++
        return out.toString()
    }

    private fun unicode(): Char {
        val code = text.substring(at, at + UNICODE_DIGITS).toInt(HEX)
        at += UNICODE_DIGITS
        return code.toChar()
    }

    private fun bare(): String? {
        val start = at
        while (text[at] !in ",}] \n\r\t") at++
        return text.substring(start, at).takeUnless { it == "null" }
    }

    private fun skipSpace() {
        while (text[at].isWhitespace()) at++
    }

    private companion object {
        const val UNICODE_DIGITS = 4
        const val HEX = 16
    }
}
