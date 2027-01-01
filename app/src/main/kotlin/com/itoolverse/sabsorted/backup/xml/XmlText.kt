package com.itoolverse.sabsorted.backup.xml

private const val REPLACEMENT = '\uFFFD'

/** Where the two characters that XML leaves out at the top of its range begin. */
private const val NOT_CHARACTERS = '\uFFFE'

/**
 * [text] as an XML file keeps it: a character that XML 1.0 cannot hold, or half of a pair, becomes U+FFFD. Export
 * and import both use it, so a message on the phone can be compared with what a file can hold of it. Gives back
 * [text] itself when nothing was replaced.
 */
fun asXmlKeeps(text: String): String {
    var changed: StringBuilder? = null
    var at = 0
    while (at < text.length) {
        val pair = text[at].isHighSurrogate() && text.getOrNull(at + 1)?.isLowSurrogate() == true
        if (!pair && !isKept(text[at])) {
            (changed ?: StringBuilder(text).also { changed = it }).setCharAt(at, REPLACEMENT)
        }
        at += if (pair) 2 else 1
    }
    return changed?.toString() ?: text
}

private fun isKept(char: Char) =
    when (char) {
        '\t', '\n', '\r' -> true
        else -> char >= ' ' && !char.isSurrogate() && char < NOT_CHARACTERS
    }
