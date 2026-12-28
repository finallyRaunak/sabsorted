// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

/*
 * The little JSON that the records need. The debug build has no JSON library, and Android's own is
 * only a stub in JVM tests.
 */

private const val MAX_DEPTH = 8

internal fun jsonBytes(value: Map<String, Any>): ByteArray =
    StringBuilder()
        .also {
            it.json(value)
        }.toString()
        .toByteArray()

private fun StringBuilder.json(value: Any?) {
    when (value) {
        is Map<*, *> -> list('{', '}', value.entries) { quoted(it.key.toString()).append(':').json(it.value) }
        is List<*> -> list('[', ']', value) { json(it) }
        is String -> quoted(value)
        is Int, is Long, is Boolean -> append(value)
        else -> error("Not a value of a record")
    }
}

private fun <T> StringBuilder.list(
    open: Char,
    close: Char,
    items: Iterable<T>,
    item: StringBuilder.(T) -> Unit,
) {
    append(open)
    items.forEachIndexed { index, each ->
        if (index > 0) append(',')
        item(each)
    }
    append(close)
}

private const val FIRST_PRINTABLE = ' '
private const val HEX = 16
private const val HEX_DIGITS = 4

private fun StringBuilder.quoted(text: String): StringBuilder {
    append('"')
    for (char in text) {
        when {
            char == '"' || char == '\\' -> append('\\').append(char)
            char < FIRST_PRINTABLE -> append("\\u").append(char.code.toString(HEX).padStart(HEX_DIGITS, '0'))
            else -> append(char)
        }
    }
    return append('"')
}

/** The object in [bytes]. Anything else is a damaged file. */
internal fun parseJson(bytes: ByteArray): Map<*, *> {
    val parser = Parser(bytes.decodeToString())
    // Number formats and short input surface as these two.
    val value =
        try {
            parser.value(0).also { parser.end() }
        } catch (ignored: IllegalArgumentException) {
            refuse(BackupFailure.DAMAGED)
        } catch (ignored: IndexOutOfBoundsException) {
            refuse(BackupFailure.DAMAGED)
        }
    return value as? Map<*, *> ?: refuse(BackupFailure.DAMAGED)
}

private class Parser(
    private val text: String,
) {
    private var at = 0

    fun end() {
        space()
        require(at == text.length)
    }

    fun value(depth: Int): Any? {
        require(depth < MAX_DEPTH)
        space()
        return when (text[at]) {
            '{' -> objectValue(depth)
            '[' -> mutableListOf<Any?>().also { list -> items(']') { list.add(value(depth + 1)) } }
            '"' -> string()
            't' -> word("true", true)
            'f' -> word("false", false)
            'n' -> word("null", null)
            else -> number()
        }
    }

    private fun objectValue(depth: Int): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        items('}') {
            space()
            val key = string()
            space()
            require(text[at++] == ':')
            map[key] = value(depth + 1)
        }
        return map
    }

    private fun items(
        close: Char,
        item: () -> Unit,
    ) {
        at++
        space()
        if (text[at] == close) {
            at++
            return
        }
        do {
            item()
            space()
            val next = text[at++]
            require(next == ',' || next == close)
        } while (next == ',')
    }

    private fun string(): String {
        require(text[at++] == '"')
        val out = StringBuilder()
        while (text[at] != '"') {
            val char = text[at++]
            out.append(if (char == '\\') escaped() else char)
        }
        at++
        return out.toString()
    }

    private fun escaped(): Char =
        when (val char = text[at++]) {
            '"', '\\', '/' -> {
                char
            }

            'b' -> {
                '\b'
            }

            'f' -> {
                '\u000c'
            }

            'n' -> {
                '\n'
            }

            'r' -> {
                '\r'
            }

            't' -> {
                '\t'
            }

            'u' -> {
                text
                    .substring(at, at + HEX_DIGITS)
                    .toInt(HEX)
                    .toChar()
                    .also { at += HEX_DIGITS }
            }

            else -> {
                throw IllegalArgumentException("Not an escape")
            }
        }

    private fun word(
        word: String,
        value: Boolean?,
    ): Boolean? {
        require(text.startsWith(word, at))
        at += word.length
        return value
    }

    private fun number(): Number {
        val from = at
        while (at < text.length && text[at] in "+-.eE0123456789") at++
        val digits = text.substring(from, at)
        return digits.toLongOrNull() ?: digits.toDouble()
    }

    private fun space() {
        while (at < text.length && text[at] in " \t\r\n") at++
    }
}
