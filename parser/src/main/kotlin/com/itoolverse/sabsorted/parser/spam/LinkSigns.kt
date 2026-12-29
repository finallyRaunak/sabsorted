// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What makes an address itself look odd (RULE-42).

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.text.Link

private const val SHORTENERS_FILE = "/com/itoolverse/sabsorted/parser/link-shorteners.txt"
private const val IP_PARTS = 4
private const val IP_PART_DIGITS = 3

// The scripts whose letters pass for one another. Indian and other scripts are left out on purpose:
// their words are often written against a link, and a language is never a sign of risk.
private val LOOK_ALIKE_SCRIPTS =
    setOf(
        Character.UnicodeScript.LATIN,
        Character.UnicodeScript.CYRILLIC,
        Character.UnicodeScript.GREEK,
        Character.UnicodeScript.ARMENIAN,
        Character.UnicodeScript.CHEROKEE,
    )

private val shorteners: Set<String> by lazy {
    val stream = checkNotNull(Link::class.java.getResourceAsStream(SHORTENERS_FILE)) { "Missing link shorteners" }
    stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
        lines.map { it.trim().lowercase() }.filterNot { it.isEmpty() || it.startsWith("#") }.toHashSet()
    }
}

/** A bare IP number, `@` before the host, mixed scripts, an encoded name or an app file. */
internal fun isOddLink(link: Link): Boolean {
    val labels = link.host.split('.')
    return isIpNumber(labels) ||
        link.hasUserInfo ||
        labels.any(::mixesScripts) ||
        labels.any { it.startsWith("xn--") } ||
        isAppFileLink(link)
}

internal fun isAppFileLink(link: Link): Boolean = link.path.trimEnd('/').endsWith(".apk", ignoreCase = true)

internal fun isShortenedLink(link: Link): Boolean = link.host.removePrefix("www.") in shorteners

// Four short numbers, or one long number that stands for all four.
private fun isIpNumber(labels: List<String>): Boolean {
    val digits = labels.all { label -> label.isNotEmpty() && label.all { it in '0'..'9' } }
    // A colon is left in a host only by an IPv6 address in brackets.
    if (labels.any { ':' in it }) return true
    return digits && (labels.size == 1 || (labels.size == IP_PARTS && labels.all { it.length <= IP_PART_DIGITS }))
}

private fun mixesScripts(label: String): Boolean =
    label
        .codePoints()
        .toArray()
        .map { Character.UnicodeScript.of(it) }
        .filter { it in LOOK_ALIKE_SCRIPTS }
        .distinct()
        .size > 1
