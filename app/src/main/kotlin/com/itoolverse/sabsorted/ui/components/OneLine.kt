package com.itoolverse.sabsorted.ui.components

// With the no-break and line separator characters, which \s leaves out.
private val WHITE_SPACE = Regex("[\\s\\p{Z}\\u0085]+")

/** For a line that holds a message or a name: a line break in it would hide the rest. */
internal fun oneLine(text: String): String = text.replace(WHITE_SPACE, " ").trim()
