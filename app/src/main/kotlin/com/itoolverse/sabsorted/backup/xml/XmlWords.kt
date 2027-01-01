// The words of the markup: names, values, references and what is only passed over.

package com.itoolverse.sabsorted.backup.xml

private const val MAX_REFERENCE = 10
private const val MAX_DECLARATION = 200
private const val HEX = 16
private const val DECIMAL = 10
private val NAMED = mapOf("amp" to '&', "lt" to '<', "gt" to '>', "quot" to '"', "apos" to '\'')
private val DECLARES = Regex("""^xml\s""")
private val READABLE = setOf("utf-8", "utf8", "us-ascii")
private val ENCODING = Regex("""encoding\s*=\s*["']([^"']*)["']""")

internal fun XmlChars.expect(wanted: Char) {
    if (need() != wanted) throw XmlBroken()
}

/** The "?" is next. Only the declaration of the file is looked at, for its encoding. */
internal fun XmlChars.instruction() {
    read()
    val head = StringBuilder()
    var last = ' '
    var char = need()
    while (last != '?' || char != '>') {
        if (head.length < MAX_DECLARATION) head.append(char)
        last = char
        char = need()
    }
    val named = ENCODING.find(head)?.takeIf { DECLARES.containsMatchIn(head) } ?: return
    val encoding = named.groupValues[1].lowercase()
    if (encoding !in READABLE) throw XmlRefused()
}

/** The "!" is next: a comment or a block of plain text. Anything else declares something. */
internal fun XmlChars.declaration(inRoot: Boolean) {
    read()
    when (need()) {
        '-' -> {
            word("-")
            skipPast('-')
        }

        '[' -> {
            word("CDATA[")
            if (!inRoot) throw XmlBroken()
            skipPast(']')
        }

        else -> {
            throw XmlRefused()
        }
    }
}

private fun XmlChars.word(text: String) {
    for (wanted in text) if (need() != wanted) throw XmlRefused()
}

/** Reads until [mark] twice and then ">" have gone by. */
private fun XmlChars.skipPast(mark: Char) {
    var marks = 0
    var char = need()
    while (char != '>' || marks < 2) {
        marks = if (char == mark) marks + 1 else 0
        char = need()
    }
}

/** A quoted value, each character with whether it was written as itself. */
internal inline fun XmlChars.value(add: (Char, Boolean) -> Unit) {
    val quote = need()
    if (quote != '"' && quote != '\'') throw XmlBroken()
    var char = need()
    while (char != quote) {
        when (char) {
            '<' -> throw XmlBroken()
            '&' -> referred(add)
            else -> add(char, true)
        }
        char = need()
    }
}

/** A number may name half of an emoji, as other tools write them. The two halves then meet in the text. */
internal inline fun XmlChars.referred(add: (Char, Boolean) -> Unit) {
    for (char in Character.toChars(reference())) add(char, false)
}

internal fun XmlChars.reference(): Int {
    val name = StringBuilder()
    var char = need()
    while (char != ';') {
        if (name.length >= MAX_REFERENCE) throw XmlBroken()
        name.append(char)
        char = need()
    }
    val code =
        when {
            name.startsWith("#x") -> name.substring(2).toIntOrNull(HEX)
            name.startsWith("#") -> name.substring(1).toIntOrNull(DECIMAL)
            else -> NAMED[name.toString()]?.code
        }
    if (code == null || !Character.isValidCodePoint(code)) throw XmlBroken()
    return code
}

internal fun XmlChars.name(longest: Int): String {
    val name = StringBuilder()
    var char = peek()
    while (char != END && !isSpace(char) && char.toChar() !in "/>=<\"'&") {
        if (name.length >= longest) throw XmlOverLimit()
        name.append(need())
        char = peek()
    }
    if (name.isEmpty()) throw XmlBroken()
    return name.toString()
}

internal fun XmlChars.space(): Boolean {
    var any = false
    while (isSpace(peek())) {
        read()
        any = true
    }
    return any
}
